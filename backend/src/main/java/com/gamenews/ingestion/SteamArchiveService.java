package com.gamenews.ingestion;

import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.articles.Source;
import com.gamenews.common.api.ApiException;
import com.gamenews.common.concurrent.SingleFlight;
import com.gamenews.games.Game;
import com.gamenews.games.GameRepository;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Loads older Steam announcement pages and owns the archive cursor/cooldown state. */
@Service
class SteamArchiveService {
    private static final int ARCHIVE_COOLDOWN_SECONDS = 5;

    private final SteamProperties properties;
    private final SteamCatalog catalog;
    private final SteamAppCollector collector;
    private final ArticleRepository articles;
    private final GameRepository games;
    private final SingleFlight<Long, SteamIngestionService.ArchiveResult> runningArchives = new SingleFlight<>();
    private final LinkedHashMap<Long, Instant> nextArchive = new LinkedHashMap<>(128, 0.75f, true);

    SteamArchiveService(SteamProperties properties, SteamCatalog catalog, SteamAppCollector collector,
                        ArticleRepository articles, GameRepository games) {
        this.properties = properties;
        this.catalog = catalog;
        this.collector = collector;
        this.articles = articles;
        this.games = games;
    }

    boolean isEnabled() {
        return properties.isEnabled() && catalog.isSourceActive();
    }

    SteamIngestionService.ArchiveResult collectOlderForGame(long gameId, int count) {
        if (!properties.isEnabled()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "INGESTION_DISABLED", "Steam 수집이 비활성화되어 있습니다.");
        var game = archiveGame(gameId);
        Source source = catalog.source();
        if (!source.isActive()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SOURCE_DISABLED", "Steam 출처가 비활성화되어 있습니다.");
        if (game.isArchiveExhausted()) return archiveResult(gameId, new SteamGameResult(), true);

        var flight = runningArchives.join(gameId);
        if (!flight.owner()) return awaitArchive(flight.future());
        synchronized (nextArchive) {
            if (Instant.now().isBefore(nextArchive.getOrDefault(gameId, Instant.EPOCH))) {
                flight.fail(archiveRateLimited());
                flight.close();
                throw archiveRateLimited();
            }
        }

        try {
            var result = collectArchive(source, archiveGame(gameId), count);
            flight.complete(result);
            return result;
        } catch (RuntimeException | Error error) {
            flight.fail(error);
            throw error;
        } finally {
            synchronized (nextArchive) {
                nextArchive.put(gameId, Instant.now().plusSeconds(ARCHIVE_COOLDOWN_SECONDS));
                if (nextArchive.size() > 4096) nextArchive.pollFirstEntry();
            }
            flight.close();
        }
    }

    private SteamIngestionService.ArchiveResult collectArchive(Source source, Game game, int count) {
        long gameId = game.getId();
        if (game.isArchiveExhausted()) return archiveResult(gameId, new SteamGameResult(), true);
        Long cursor = game.getArchiveCursorEpoch();
        if (cursor == null) {
            cursor = articles.findOldestPublishedAtByGameId(gameId)
                .map(oldest -> Math.max(1, oldest.getEpochSecond() - 1)).orElse(null);
        }
        var result = collector.collect(source, game.getSteamAppId(), game.getName(), false, new SteamNewsPage(count, cursor, true), () -> {});
        if (result == null) throw archiveRateLimited();
        if (result.pageFailed) throw archiveUnavailable();

        Instant checkedAt = Instant.now();
        if (result.nextEndDate == null || cursor != null && result.nextEndDate >= cursor) {
            games.exhaustArchive(gameId, cursor == null ? Long.MAX_VALUE : cursor, checkedAt);
        } else {
            games.advanceArchiveCursor(gameId, result.nextEndDate, checkedAt);
        }
        return archiveResult(gameId, result, archiveGame(gameId).isArchiveExhausted());
    }

    private Game archiveGame(long gameId) {
        return games.findById(gameId).orElseThrow(ApiException::gameNotFound);
    }

    private SteamIngestionService.ArchiveResult archiveResult(long gameId, SteamGameResult result, boolean exhausted) {
        return new SteamIngestionService.ArchiveResult(gameId, result.fetched, result.saved, result.duplicates, exhausted,
            articles.countByGameIdAndStatus(gameId, Article.Status.PUBLISHED));
    }

    private static SteamIngestionService.ArchiveResult awaitArchive(CompletableFuture<SteamIngestionService.ArchiveResult> active) {
        try {
            return active.get(8, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException error) {
            if (error.getCause() instanceof ApiException failure) throw failure;
        } catch (TimeoutException ignored) {
            // 기다리던 요청은 종료하고 진행 중인 수집은 계속한다.
        }
        throw archiveUnavailable();
    }

    private static ApiException archiveRateLimited() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ARCHIVE_RATE_LIMITED", "잠시 후 이전 Steam 공지를 다시 불러와 주세요.");
    }

    private static ApiException archiveUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ARCHIVE_UNAVAILABLE", "이전 Steam 공지를 불러오지 못했습니다.");
    }
}
