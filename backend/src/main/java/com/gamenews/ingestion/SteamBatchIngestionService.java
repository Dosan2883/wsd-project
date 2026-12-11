package com.gamenews.ingestion;

import com.gamenews.games.GameRepository;
import com.gamenews.games.Game;
import com.gamenews.articles.*;
import com.gamenews.common.api.ApiException;
import com.gamenews.common.text.TextExcerpt;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
class SteamBatchIngestionService {
    private static final Logger logger = LoggerFactory.getLogger(SteamBatchIngestionService.class);

    private record ArchivePage(Game game, long endDate, int firstPageSize) {}

    private static final int STARTUP_REFRESH_COUNT = 10;
    private static final long REQUEST_PAUSE_MS = 120;

    private final SteamProperties properties;
    private final SteamCatalog catalog;
    private final SteamAppCollector collector;
    private final IngestionRunRepository runs;
    private final IngestionLease lease;
    private final ArticleRepository articles;
    private final GameRepository games;
    private final SteamArticleRepair repair;

    SteamBatchIngestionService(SteamProperties properties, SteamCatalog catalog, SteamAppCollector collector,
                               IngestionRunRepository runs, IngestionLease lease, ArticleRepository articles,
                               GameRepository games, SteamArticleRepair repair) {
        this.properties = properties;
        this.catalog = catalog;
        this.collector = collector;
        this.runs = runs;
        this.lease = lease;
        this.articles = articles;
        this.games = games;
        this.repair = repair;
    }

    // 외부 요청 전체를 감싸는 DB 트랜잭션을 열지 않는다.
    SteamIngestionService.RunView collect(IngestionRun.Trigger trigger) {
        return collect(trigger, savedCount -> {});
    }

    SteamIngestionService.RunView collect(IngestionRun.Trigger trigger, IntConsumer onSavedCount) {
        return runCollection(trigger, batch -> {
            for (var game : catalog.allGames()) {
                batch.record(collector.collect(batch.source, game.getSteamAppId(), game.getName(), false, null, batch.renew));
                onSavedCount.accept(batch.totals.saved);
            }
        }).run();
    }

    SteamIngestionService.TargetResult collectUpTo(IngestionRun.Trigger trigger, int targetNewsCount) {
        return collectUpTo(trigger, targetNewsCount, publishedCount -> {});
    }

    SteamIngestionService.TargetResult collectUpTo(IngestionRun.Trigger trigger, int targetNewsCount, LongConsumer onPublishedCount) {
        if (targetNewsCount < 10 || targetNewsCount > 2000) throw new IllegalArgumentException("공개 뉴스 목표는 10~2000건이어야 합니다.");
        return runCollection(trigger, batch -> collectTarget(batch, trigger, targetNewsCount, onPublishedCount));
    }

    private SteamIngestionService.TargetResult runCollection(IngestionRun.Trigger trigger, Consumer<CollectionBatch> work) {
        if (!properties.isEnabled()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INGESTION_DISABLED", "Steam 수집이 비활성화되어 있습니다.");
        Source source = catalog.prepare();
        if (!source.isActive()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SOURCE_DISABLED", "Steam 출처가 비활성화되어 있습니다.");
        String owner = UUID.randomUUID().toString();
        if (!lease.acquire(source.getId(), owner)) throw new ApiException(HttpStatus.CONFLICT, "INGESTION_RUNNING", "이미 Steam 뉴스를 수집 중입니다. 잠시 후 이력을 확인해 주세요.");
        try {
            runs.closeInterrupted(source.getId(), Instant.now(), "이전 실행이 종료되지 않아 실행권 만료 후 실패로 기록했습니다.", IngestionRun.Status.FAILED, IngestionRun.Status.RUNNING);
            IngestionRun run = runs.saveAndFlush(new IngestionRun(source, trigger));
            var batch = new CollectionBatch(source, () -> lease.renew(source.getId(), owner));
            try {
                work.accept(batch);
            } catch (RuntimeException error) {
                batch.totals.fail("Steam 전체 수집을 계속 진행하지 못했습니다.");
                logger.warn("Steam 전체 수집 중단 ({})", error.getClass().getSimpleName(), error);
            }
            var totals = batch.totals;
            var status = totals.failed == 0 && !batch.incomplete ? IngestionRun.Status.SUCCESS
                : totals.saved + totals.duplicates == 0 && batch.publishedCount == 0 ? IngestionRun.Status.FAILED : IngestionRun.Status.PARTIAL;
            String summary = totals.errors.isEmpty() ? null : TextExcerpt.limit(String.join("\n", totals.errors), 1000);
            run.finish(status, totals.fetched, totals.saved, totals.duplicates, totals.failed, summary);
            runs.saveAndFlush(run);
            return new SteamIngestionService.TargetResult(SteamIngestionService.RunView.from(runs.findById(run.getId()).orElseThrow()),
                Set.copyOf(batch.gameIds), batch.publishedCount);
        } finally { lease.release(source.getId(), owner); }
    }

    private void collectTarget(CollectionBatch batch, IngestionRun.Trigger trigger, int target, LongConsumer onPublishedCount) {
        refreshPublishedCount(batch, onPublishedCount);
        boolean needsBackfill = batch.publishedCount < target;
        try {
            int repairFailures = repair.reclean(batch.source.getId(), batch.renew);
            if (repairFailures > 0) {
                batch.incomplete = true;
                batch.totals.note("기존 Steam 기사 재정제 실패 " + repairFailures + "건");
            }
        } catch (RuntimeException error) {
            batch.incomplete = true;
            batch.totals.note("기존 Steam 기사 재정제를 계속 진행하지 못했습니다.");
            logger.warn("Steam 기사 재정제 중단 ({})", error.getClass().getSimpleName(), error);
        }

        var orderedGames = catalog.allGames().stream().sorted(Comparator.comparingInt(SteamBatchIngestionService::seedPriority)).toList();
        var firstPages = new ArrayList<ArchivePage>();
        int refreshCount = trigger == IngestionRun.Trigger.MANUAL ? properties.getCount() : STARTUP_REFRESH_COUNT;
        for (int index = 0; index < orderedGames.size(); index++) {
            long missing = target - batch.publishedCount;
            int count = missing > 0 ? pageSize(missing, orderedGames.size() - index, 25) : refreshCount;
            var game = orderedGames.get(index);
            var result = collectPage(batch, game, new SteamNewsPage(count, null), onPublishedCount);
            if (needsBackfill && !result.pageFailed && result.nextEndDate != null) {
                firstPages.add(new ArchivePage(game, result.nextEndDate, result.fetched));
            }
        }

        refreshPublishedCount(batch, onPublishedCount);
        // 공지가 활발한 게임부터 시작하고, 다음 페이지가 있는 게임을 한 번씩 순환한다.
        firstPages.sort(Comparator.comparingInt(ArchivePage::firstPageSize).reversed());
        var archives = new ArrayDeque<>(firstPages);
        int archiveRequests = Math.max(archives.size() * 2, Math.ceilDiv(target, 25));
        while (!archives.isEmpty() && archiveRequests-- > 0) {
            if (batch.publishedCount >= target) break;
            int count = pageSize(target - batch.publishedCount, archives.size(), 100);
            var archive = archives.removeFirst();
            var result = collectPage(batch, archive.game(), new SteamNewsPage(count, archive.endDate()), onPublishedCount);
            if (!result.pageFailed && (result.nextEndDate == null || result.nextEndDate >= archive.endDate())) {
                games.exhaustArchive(archive.game().getId(), archive.endDate(), Instant.now());
            } else if (!result.pageFailed) {
                games.advanceArchiveCursor(archive.game().getId(), result.nextEndDate, Instant.now());
                archives.addLast(new ArchivePage(archive.game(), result.nextEndDate, archive.firstPageSize()));
            }
            if (batch.publishedCount >= target) refreshPublishedCount(batch, onPublishedCount);
        }

        refreshPublishedCount(batch, onPublishedCount);
        if (batch.publishedCount < target) {
            batch.incomplete = true;
            batch.totals.errors.addFirst("공개 뉴스 목표 " + target + "건 중 " + batch.publishedCount + "건을 확보했습니다.");
        }
    }

    private void refreshPublishedCount(CollectionBatch batch, LongConsumer onPublishedCount) {
        batch.publishedCount = articles.countByStatus(Article.Status.PUBLISHED);
        onPublishedCount.accept(batch.publishedCount);
    }

    private SteamGameResult collectPage(CollectionBatch batch, Game game, SteamNewsPage page, LongConsumer onPublishedCount) {
        if (batch.requestedPage) {
            try {
                Thread.sleep(REQUEST_PAUSE_MS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Steam 뉴스 수집이 중단되었습니다.", error);
            }
        }
        batch.requestedPage = true;
        // 실행권이 만료된 작업은 해당 페이지에 쓰기를 시도하지 않는다.
        batch.renew.run();
        var result = collector.collect(batch.source, game.getSteamAppId(), game.getName(), false, page, batch.renew);
        batch.record(result);
        batch.publishedCount += result.saved;
        onPublishedCount.accept(batch.publishedCount);
        return result;
    }

    private static int seedPriority(Game game) {
        for (int index = 0; index < SteamCatalog.GAMES.size(); index++) {
            if (SteamCatalog.GAMES.get(index).appId() == game.getSteamAppId()) return index;
        }
        return SteamCatalog.GAMES.size();
    }

    private static int pageSize(long missing, int games, int max) {
        return (int) Math.min(max, Math.max(10, Math.ceilDiv(missing, games) + 2));
    }

    private static final class CollectionBatch {
        final Source source;
        final Runnable renew;
        final SteamGameResult totals = new SteamGameResult();
        final Set<Long> gameIds = new LinkedHashSet<>();
        long publishedCount;
        boolean incomplete;
        boolean requestedPage;

        CollectionBatch(Source source, Runnable renew) {
            this.source = source;
            this.renew = renew;
        }

        void record(SteamGameResult result) {
            totals.add(result);
            if (result.gameId != null) gameIds.add(result.gameId);
        }
    }

}
