package com.gamenews.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.gamenews.articles.*;
import com.gamenews.auth.ApiException;
import java.net.URI;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SteamIngestionService {
    public record RunView(Long id, String source, IngestionRun.Trigger trigger, IngestionRun.Status status,
                          Instant startedAt, Instant finishedAt, int fetchedCount, int savedCount,
                          int duplicateCount, int failedCount, String errorSummary) {
        static RunView from(IngestionRun run) {
            return new RunView(run.getId(), run.getSource().getName(), run.getTrigger(), run.getStatus(), run.getStartedAt(),
                run.getFinishedAt(), run.getFetchedCount(), run.getSavedCount(), run.getDuplicateCount(), run.getFailedCount(), run.getErrorSummary());
        }
    }
    public record RunPage(List<RunView> items, int page, int size, long totalElements, int totalPages,
                          boolean enabled, boolean schedulingEnabled, long intervalMs) {}
    public record TargetResult(RunView run, Set<Long> collectedGameIds, long publishedCount) {}

    private record NewsPage(int count, Long endDate) {}
    private record FlightKey(long appId, Long endDate) {}
    private record ArchivePage(Game game, long endDate, int firstPageSize) {}

    private static final int STARTUP_REFRESH_COUNT = 10;
    private static final long REQUEST_PAUSE_MS = 120;

    private final SteamProperties properties;
    private final SteamCatalog catalog;
    private final SteamGateway client;
    private final SteamContent content;
    private final ArticleStore store;
    private final IngestionRunRepository runs;
    private final IngestionLease lease;
    private final ArticleRepository articles;
    private final SteamArticleRepair repair;
    private final ApplicationEventPublisher events;
    private final Semaphore onDemandSlots = new Semaphore(4);
    // 두 맵은 runningApps 잠금 아래에서만 읽고 변경한다.
    private final Map<FlightKey, CompletableFuture<GameResult>> runningApps = new HashMap<>();
    private final LinkedHashMap<Long, Instant> nextRefresh = new LinkedHashMap<>(128, 0.75f, true);

    public SteamIngestionService(SteamProperties properties, SteamCatalog catalog, SteamGateway client, SteamContent content,
                                 ArticleStore store, IngestionRunRepository runs, IngestionLease lease,
                                 ArticleRepository articles, SteamArticleRepair repair, ApplicationEventPublisher events) {
        this.properties = properties; this.catalog = catalog; this.client = client; this.content = content;
        this.store = store; this.runs = runs; this.lease = lease;
        this.articles = articles; this.repair = repair; this.events = events;
    }

    // 외부 요청 전체를 감싸는 DB 트랜잭션을 열지 않는다.
    public RunView collect(IngestionRun.Trigger trigger) {
        return collect(trigger, savedCount -> {});
    }

    public RunView collect(IngestionRun.Trigger trigger, IntConsumer onSavedCount) {
        return runCollection(trigger, batch -> {
            for (var game : catalog.allGames()) {
                batch.record(collectGame(batch.source, game.getSteamAppId(), game.getName(), false, null, batch.renew));
                onSavedCount.accept(batch.totals.saved);
            }
        }).run();
    }

    public TargetResult collectUpTo(IngestionRun.Trigger trigger, int targetNewsCount) {
        return collectUpTo(trigger, targetNewsCount, publishedCount -> {});
    }

    public TargetResult collectUpTo(IngestionRun.Trigger trigger, int targetNewsCount, LongConsumer onPublishedCount) {
        if (targetNewsCount < 10 || targetNewsCount > 2000) throw new IllegalArgumentException("공개 뉴스 목표는 10~2000건이어야 합니다.");
        return runCollection(trigger, batch -> collectTarget(batch, trigger, targetNewsCount, onPublishedCount));
    }

    private TargetResult runCollection(IngestionRun.Trigger trigger, Consumer<CollectionBatch> work) {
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
                LoggerFactory.getLogger(getClass()).warn("Steam 전체 수집 중단 ({})", error.getClass().getSimpleName());
            }
            var totals = batch.totals;
            var status = totals.failed == 0 && !batch.incomplete ? IngestionRun.Status.SUCCESS
                : totals.saved + totals.duplicates == 0 && batch.publishedCount == 0 ? IngestionRun.Status.FAILED : IngestionRun.Status.PARTIAL;
            String summary = totals.errors.isEmpty() ? null : TextExcerpt.limit(String.join("\n", totals.errors), 1000);
            run.finish(status, totals.fetched, totals.saved, totals.duplicates, totals.failed, summary);
            runs.saveAndFlush(run);
            return new TargetResult(RunView.from(runs.findById(run.getId()).orElseThrow()), Set.copyOf(batch.gameIds), batch.publishedCount);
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
            LoggerFactory.getLogger(getClass()).warn("Steam 기사 재정제 중단 ({})", error.getClass().getSimpleName());
        }

        var games = catalog.allGames().stream().sorted(Comparator.comparingInt(SteamIngestionService::seedPriority)).toList();
        var firstPages = new ArrayList<ArchivePage>();
        int refreshCount = trigger == IngestionRun.Trigger.MANUAL ? properties.getCount() : STARTUP_REFRESH_COUNT;
        for (int index = 0; index < games.size(); index++) {
            long missing = target - batch.publishedCount;
            int count = missing > 0 ? pageSize(missing, games.size() - index, 25) : refreshCount;
            var game = games.get(index);
            var result = collectPage(batch, game, new NewsPage(count, null), onPublishedCount);
            if (needsBackfill && result.nextEndDate != null) {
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
            var result = collectPage(batch, archive.game(), new NewsPage(count, archive.endDate()), onPublishedCount);
            if (result.nextEndDate != null && result.nextEndDate < archive.endDate()) {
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

    private GameResult collectPage(CollectionBatch batch, Game game, NewsPage page, LongConsumer onPublishedCount) {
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
        var result = collectGame(batch.source, game.getSteamAppId(), game.getName(), false, page, batch.renew);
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

    public void collectForApp(long appId, String gameName) {
        if (!properties.isEnabled()) return;
        try {
            Source source = catalog.source();
            if (source.isActive()) collectGame(source, appId, gameName, true, null, () -> {});
        } catch (RuntimeException error) {
            LoggerFactory.getLogger(getClass()).warn("AppID {} 즉시 수집 준비 실패: {}", appId, error.getClass().getSimpleName());
        }
    }

    private GameResult collectGame(Source source, long appId, String gameName, boolean onDemand, NewsPage page, Runnable renew) {
        var key = new FlightKey(appId, page == null ? null : page.endDate());
        var own = new CompletableFuture<GameResult>();
        CompletableFuture<GameResult> active;
        synchronized (runningApps) {
            active = runningApps.get(key);
            if (active == null) {
                if (onDemand && (Instant.now().isBefore(nextRefresh.getOrDefault(appId, Instant.EPOCH))
                    || !onDemandSlots.tryAcquire())) return null;
                runningApps.put(key, own);
            }
        }
        if (active != null) return awaitGame(appId, active, onDemand);

        try {
            GameResult result = fetchAndSave(source, appId, gameName, onDemand, page, renew);
            synchronized (runningApps) {
                if (key.endDate() == null) {
                    nextRefresh.put(appId, Instant.now().plusSeconds(result.failed == 0 ? 600 : 30));
                    if (nextRefresh.size() > 4096) nextRefresh.pollFirstEntry();
                }
            }
            own.complete(result);
            if (onDemand && result.createdGame) events.publishEvent(new SteamGameRegistered(result.gameId));
            if (onDemand && result.failed > 0) {
                LoggerFactory.getLogger(getClass()).warn("AppID {} 즉시 수집 실패 항목 {}건: {}", appId, result.failed, result.errors.getFirst());
            }
            return result;
        } catch (RuntimeException | Error error) {
            own.completeExceptionally(error);
            throw error;
        } finally {
            synchronized (runningApps) { runningApps.remove(key); }
            if (onDemand) onDemandSlots.release();
        }
    }

    private static GameResult awaitGame(long appId, CompletableFuture<GameResult> active, boolean onDemand) {
        try {
            return onDemand ? active.get(6, TimeUnit.SECONDS) : active.get();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ignored) {
            // 기다릴 수 없으면 DB에 저장된 뉴스만 조회한다.
        }
        var result = new GameResult();
        result.fail("AppID " + appId + ": 진행 중인 수집 결과를 기다리지 못했습니다.");
        return result;
    }

    private GameResult fetchAndSave(Source source, long appId, String gameName, boolean onDemand, NewsPage page, Runnable renew) {
        var result = new GameResult();
        try {
            renew.run();
            var items = page != null ? client.fetch(appId, page.count(), page.endDate())
                : onDemand ? client.fetchOnDemand(appId) : client.fetch(appId);
            result.fetched = items.size();
            renew.run();
            // Steam에서 해당 게임 응답을 받은 뒤에만 공개 게임 목록에 추가한다.
            var registration = catalog.registerGame(appId, gameName);
            var game = registration.game();
            result.gameId = game.getId();
            result.createdGame = registration.created();
            for (int i = 0; i < items.size(); i++) {
                renew.run();
                try {
                    var stored = storeItem(source, game, items.get(i));
                    if (stored.created()) result.saved++; else result.duplicates++;
                    long nextEndDate = items.get(i).path("date").asLong() - 1;
                    if (nextEndDate > 0 && (result.nextEndDate == null || nextEndDate < result.nextEndDate)) {
                        result.nextEndDate = nextEndDate;
                    }
                } catch (RuntimeException error) {
                    result.fail("AppID " + appId + " 항목 " + (i + 1) + ": " + itemError(error));
                }
            }
        } catch (RuntimeException error) {
            result.fail("AppID " + appId + ": " + (error instanceof SteamNewsClient.FetchException
                ? error.getMessage() : "게임 수집 중 오류가 발생했습니다."));
        }
        return result;
    }

    private ArticleStore.Stored storeItem(Source source, Game game, JsonNode item) {
        if (!item.isObject() || !"steam_community_announcements".equals(text(item, "feedname"))) throw invalid();
        if (item.has("appid") && (!item.path("appid").canConvertToLong() || item.path("appid").asLong() != game.getSteamAppId())) throw invalid();
        var gid = item.get("gid");
        if (gid == null || !(gid.isTextual() || gid.isIntegralNumber()) || !gid.asText().matches("[0-9]{1,128}")) throw invalid();
        var date = item.get("date");
        if (date == null || !date.isIntegralNumber() || !date.canConvertToLong() || date.asLong() <= 0) throw invalid();
        String url = text(item, "url");
        if (!safeOriginal(url)) throw invalid();
        var clean = content.clean(text(item, "contents"));
        return store.store(new ArticleStore.Draft(source.getId(), game.getId(), gid.asText(),
            content.title(text(item, "title")), clean.body(), url, Instant.ofEpochSecond(date.asLong()), false,
            clean.excerpt(), clean.thumbnailUrl(), clean.bodyBbcode(),
            clean.bodyBbcode() == null ? Article.BodyFormat.PLAIN : Article.BodyFormat.STEAM_BBCODE));
    }

    private static final class GameResult {
        int fetched, saved, duplicates, failed;
        Long gameId, nextEndDate;
        boolean createdGame;
        final List<String> errors = new ArrayList<>();

        void fail(String message) {
            failed++;
            note(message);
        }

        void note(String message) {
            if (errors.size() < 12) errors.add(message);
        }

        void add(GameResult other) {
            fetched += other.fetched;
            saved += other.saved;
            duplicates += other.duplicates;
            failed += other.failed;
            errors.addAll(other.errors.subList(0, Math.min(12 - errors.size(), other.errors.size())));
        }
    }

    private static final class CollectionBatch {
        final Source source;
        final Runnable renew;
        final GameResult totals = new GameResult();
        final Set<Long> gameIds = new LinkedHashSet<>();
        long publishedCount;
        boolean incomplete;
        boolean requestedPage;

        CollectionBatch(Source source, Runnable renew) {
            this.source = source;
            this.renew = renew;
        }

        void record(GameResult result) {
            totals.add(result);
            if (result.gameId != null) gameIds.add(result.gameId);
        }
    }

    @Transactional(readOnly = true)
    public RunPage history(int page, int size) {
        var result = runs.findAll(PageRequest.of(page, size, Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id"))));
        return new RunPage(result.stream().map(RunView::from).toList(), page, size, result.getTotalElements(), result.getTotalPages(),
            properties.isEnabled(), properties.isEnabled() && properties.isSchedulingEnabled(), properties.getIntervalMs());
    }
    private static String text(JsonNode item, String key) {
        var value = item.get(key); if (value == null || !value.isTextual()) throw invalid(); return value.asText();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("필수 항목·게임 번호·출처·원문 주소 형식이 올바르지 않습니다."); }
    private static String itemError(RuntimeException error) {
        if (error instanceof org.springframework.dao.DataAccessException) return "DB 저장 실패";
        if (error instanceof ApiException) return "글 저장 입력 검증 실패";
        return "뉴스 항목 형식 또는 정제 결과가 올바르지 않습니다.";
    }
    private static boolean safeOriginal(String value) {
        try {
            var url = URI.create(value); String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
            return "https".equalsIgnoreCase(url.getScheme()) && url.getUserInfo() == null && value.length() <= 2048
                && (host.equals("store.steampowered.com") || host.equals("steamcommunity.com") || host.equals("www.steamcommunity.com") || host.equals("steamstore-a.akamaihd.net"));
        } catch (IllegalArgumentException error) { return false; }
    }
}
