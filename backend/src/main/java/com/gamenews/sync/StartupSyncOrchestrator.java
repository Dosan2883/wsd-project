package com.gamenews.sync;

import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.auth.ApiException;
import com.gamenews.igdb.GameMetadataEnrichmentService;
import com.gamenews.ingestion.IngestionRun;
import com.gamenews.ingestion.SteamCatalog;
import com.gamenews.ingestion.SteamIngestionService;
import com.gamenews.ingestion.SteamProperties;
import com.gamenews.pricing.ItadPriceService;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class StartupSyncOrchestrator {
    public enum Trigger { STARTUP, MANUAL }

    public enum PipelineStatus {
        IDLE, DISCOVERING_GAMES, COLLECTING_NEWS, SYNCING_GAME_DETAILS, SYNCING_PRICES, COMPLETED, PARTIAL, FAILED
    }

    public enum StageOutcome { COMPLETED, PARTIAL, FAILED, SKIPPED }

    public record StageSummary(StageOutcome outcome, int succeeded, int failed) {
        static StageSummary fromCounts(int succeeded, int failed) {
            var outcome = failed == 0 ? StageOutcome.COMPLETED : succeeded == 0 ? StageOutcome.FAILED : StageOutcome.PARTIAL;
            return new StageSummary(outcome, succeeded, failed);
        }
    }

    public record Snapshot(PipelineStatus status, Trigger trigger, Instant startedAt, Instant finishedAt,
                           long newsCount, int newsTargetCount, Map<PipelineStatus, StageSummary> stages) {}

    private static final Logger logger = LoggerFactory.getLogger(StartupSyncOrchestrator.class);

    private final SyncPipelineProperties properties;
    private final Executor executor;
    private final SteamProperties steamProperties;
    private final SteamCatalog catalog;
    private final SteamIngestionService steam;
    private final GameMetadataEnrichmentService metadata;
    private final ArticleRepository articles;
    private final ItadPriceService itad;

    private final Object executionLock = new Object();
    private final AtomicBoolean pipelineRunning = new AtomicBoolean();
    private int scheduledRuns;
    private volatile Snapshot snapshot;

    public StartupSyncOrchestrator(SyncPipelineProperties properties, @Qualifier("syncTaskExecutor") Executor executor,
                                   SteamProperties steamProperties, SteamCatalog catalog, SteamIngestionService steam,
                                   GameMetadataEnrichmentService metadata, ArticleRepository articles, ItadPriceService itad) {
        this.properties = properties;
        this.executor = executor;
        this.steamProperties = steamProperties;
        this.catalog = catalog;
        this.steam = steam;
        this.metadata = metadata;
        this.articles = articles;
        this.itad = itad;
        snapshot = new Snapshot(PipelineStatus.IDLE, null, null, null, 0, properties.startupNewsTargetCount(), Map.of());
    }

    public Snapshot status() {
        return snapshot;
    }

    @EventListener(ApplicationReadyEvent.class)
    void startOnReady() {
        if (!properties.startupEnabled()) return;
        try {
            runFullPipeline(Trigger.STARTUP);
        } catch (ApiException error) {
            logger.warn("기동 통합 동기화를 시작하지 못했습니다. ({})", error.code());
        }
    }

    public Snapshot runFullPipeline(Trigger trigger) {
        synchronized (executionLock) {
            if (scheduledRuns > 0 || !pipelineRunning.compareAndSet(false, true)) {
                throw new ApiException(HttpStatus.CONFLICT, "SYNC_RUNNING", "이미 통합 동기화 또는 예약 작업을 실행 중입니다.");
            }
        }

        var run = new PipelineRun(trigger, snapshot.newsCount());
        Snapshot accepted = run.publish(PipelineStatus.DISCOVERING_GAMES, null);
        try {
            CompletableFuture.runAsync(() -> execute(run), executor).whenComplete((ignored, error) -> {
                try {
                    if (error != null) {
                        run.publish(PipelineStatus.FAILED, Instant.now());
                        logger.warn("통합 동기화가 중단되었습니다. ({})", error.getClass().getSimpleName());
                    }
                } finally {
                    pipelineRunning.set(false);
                }
            });
        } catch (RejectedExecutionException error) {
            run.publish(PipelineStatus.FAILED, Instant.now());
            pipelineRunning.set(false);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SYNC_UNAVAILABLE", "현재 통합 동기화를 시작할 수 없습니다.");
        }
        return accepted;
    }

    public void runScheduled(Runnable task) {
        synchronized (executionLock) {
            // 예약 지연을 짧게 설정해도 기동 통합 동기화가 먼저 실행권을 얻는다.
            if (pipelineRunning.get() || (properties.startupEnabled() && snapshot.status() == PipelineStatus.IDLE)) return;
            scheduledRuns++;
        }
        try {
            task.run();
        } finally {
            synchronized (executionLock) {
                scheduledRuns--;
            }
        }
    }

    private void execute(PipelineRun run) {
        boolean collectSteam = steamProperties.isEnabled();
        run.stage(PipelineStatus.DISCOVERING_GAMES, collectSteam, () -> {
            if (!catalog.source().isActive()) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SOURCE_DISABLED", "Steam 출처가 비활성화되어 있습니다.");
            }
            int registered = catalog.ensureCatalogPool(properties.catalogTargetGames());
            var outcome = registered >= properties.catalogTargetGames() ? StageOutcome.COMPLETED : StageOutcome.PARTIAL;
            return new StageSummary(outcome, registered, 0);
        });
        run.stage(PipelineStatus.COLLECTING_NEWS, collectSteam, () -> collectNews(run));
        run.stage(PipelineStatus.SYNCING_GAME_DETAILS, properties.includeGameDetails(), () -> {
            var targets = new LinkedHashSet<>(run.collectedGameIds);
            targets.addAll(articles.findGameIdsByArticleStatus(Article.Status.PUBLISHED));
            var result = metadata.syncTargets(targets, run.trigger == Trigger.STARTUP);
            return StageSummary.fromCounts(result.available(), result.failed());
        });
        run.stage(PipelineStatus.SYNCING_PRICES, properties.includePrices(), () -> {
            var result = itad.syncAll(null);
            return StageSummary.fromCounts(result.total() - result.failed(), result.failed());
        });
        run.finish();
    }

    private StageSummary collectNews(PipelineRun run) {
        var trigger = run.trigger == Trigger.MANUAL ? IngestionRun.Trigger.MANUAL : IngestionRun.Trigger.SCHEDULED;
        var collected = steam.collectUpTo(trigger, properties.startupNewsTargetCount(), run::updateNewsCount);
        run.collectedGameIds = collected.collectedGameIds();
        run.updateNewsCount(collected.publishedCount());
        var result = collected.run();
        var outcome = switch (result.status()) {
            case SUCCESS -> StageOutcome.COMPLETED;
            case PARTIAL -> StageOutcome.PARTIAL;
            case FAILED, RUNNING -> StageOutcome.FAILED;
        };
        return new StageSummary(outcome, result.savedCount() + result.duplicateCount(), result.failedCount());
    }

    private final class PipelineRun {
        private final Trigger trigger;
        private final Instant startedAt = Instant.now();
        private final Map<PipelineStatus, StageSummary> stages = new EnumMap<>(PipelineStatus.class);
        private long newsCount;
        private Set<Long> collectedGameIds = Set.of();

        private PipelineRun(Trigger trigger, long newsCount) {
            this.trigger = trigger;
            this.newsCount = newsCount;
        }

        private Snapshot publish(PipelineStatus status, Instant finishedAt) {
            var next = new Snapshot(status, trigger, startedAt, finishedAt, newsCount,
                properties.startupNewsTargetCount(), Map.copyOf(stages));
            snapshot = next;
            return next;
        }

        private void updateNewsCount(long count) {
            newsCount = count;
            publish(PipelineStatus.COLLECTING_NEWS, null);
        }

        private void stage(PipelineStatus status, boolean included, Supplier<StageSummary> work) {
            if (!included) {
                stages.put(status, new StageSummary(StageOutcome.SKIPPED, 0, 0));
                return;
            }
            publish(status, null);
            try {
                stages.put(status, work.get());
            } catch (RuntimeException error) {
                stages.put(status, new StageSummary(StageOutcome.FAILED, 0, 0));
                String reason = error instanceof ApiException api ? api.code() : error.getClass().getSimpleName();
                logger.warn("통합 동기화 단계 {} 실행 실패 ({})", status, reason);
            }
        }

        private void finish() {
            var outcomes = stages.values().stream().map(StageSummary::outcome).toList();
            var result = PipelineStatus.COMPLETED;
            if (outcomes.contains(StageOutcome.PARTIAL)) {
                result = PipelineStatus.PARTIAL;
            } else if (outcomes.contains(StageOutcome.FAILED)) {
                result = outcomes.contains(StageOutcome.COMPLETED) ? PipelineStatus.PARTIAL : PipelineStatus.FAILED;
            }
            publish(result, Instant.now());
        }
    }
}
