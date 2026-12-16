package com.gamenews.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.gamenews.common.api.ApiException;
import com.gamenews.articles.Source;
import com.gamenews.common.concurrent.SingleFlight;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** Coordinates single-flight Steam requests and turns returned items into stored news. */
@Service
class SteamAppCollector {
    private static final Logger logger = LoggerFactory.getLogger(SteamAppCollector.class);

    private record FlightKey(long appId, Long endDate) {}

    private final SteamCatalog catalog;
    private final SteamGateway client;
    private final SteamAppDetailsClient appDetails;
    private final SteamNewsItemMapper mapper;
    private final ApplicationEventPublisher events;
    private final Semaphore onDemandSlots = new Semaphore(4);
    private final SingleFlight<FlightKey, SteamGameResult> runningApps = new SingleFlight<>();
    private final LinkedHashMap<Long, Instant> nextRefresh = new LinkedHashMap<>(128, 0.75f, true);

    SteamAppCollector(SteamCatalog catalog, SteamGateway client, SteamAppDetailsClient appDetails,
                      SteamNewsItemMapper mapper, ApplicationEventPublisher events) {
        this.catalog = catalog;
        this.client = client;
        this.appDetails = appDetails;
        this.mapper = mapper;
        this.events = events;
    }

    SteamGameResult collect(Source source, long appId, String gameName, boolean onDemand, SteamNewsPage page, Runnable renew) {
        var key = new FlightKey(appId, page == null ? null : page.endDate());
        boolean limited = onDemand || page != null && page.interactive();
        var flight = runningApps.join(key);
        if (!flight.owner()) return awaitGame(appId, flight.future(), limited);
        synchronized (nextRefresh) {
            if (onDemand && Instant.now().isBefore(nextRefresh.getOrDefault(appId, Instant.EPOCH))) {
                flight.complete(null);
                flight.close();
                return null;
            }
            if (limited && !onDemandSlots.tryAcquire()) {
                flight.complete(null);
                flight.close();
                return null;
            }
        }

        try {
            var result = fetchAndSave(source, appId, gameName, onDemand, page, renew);
            synchronized (nextRefresh) {
                if (key.endDate() == null) {
                    nextRefresh.put(appId, Instant.now().plusSeconds(result.failed == 0 ? 600 : 30));
                    if (nextRefresh.size() > 4096) nextRefresh.pollFirstEntry();
                }
            }
            flight.complete(result);
            if (onDemand && result.createdGame) events.publishEvent(new SteamGameRegistered(result.gameId));
            if (onDemand && result.failed > 0) {
                logger.warn("AppID {} 즉시 수집 실패 항목 {}건: {}", appId, result.failed, result.errors.getFirst());
            }
            return result;
        } catch (RuntimeException | Error error) {
            flight.fail(error);
            throw error;
        } finally {
            flight.close();
            if (limited) onDemandSlots.release();
        }
    }

    private static SteamGameResult awaitGame(long appId, CompletableFuture<SteamGameResult> active, boolean onDemand) {
        try {
            return onDemand ? active.get(6, TimeUnit.SECONDS) : active.get();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException ignored) {
            // 기다릴 수 없으면 DB에 저장된 뉴스만 조회한다.
        }
        var result = new SteamGameResult();
        result.pageFailed = true;
        result.fail("AppID " + appId + ": 진행 중인 수집 결과를 기다리지 못했습니다.");
        return result;
    }

    private SteamGameResult fetchAndSave(Source source, long appId, String gameName, boolean onDemand, SteamNewsPage page, Runnable renew) {
        var result = new SteamGameResult();
        try {
            renew.run();
            var items = page != null ? (page.interactive() ? client.fetchArchive(appId, page.count(), page.endDate())
                : client.fetch(appId, page.count(), page.endDate()))
                : onDemand ? client.fetchOnDemand(appId) : client.fetch(appId);
            if (page != null && page.interactive() && items.size() > page.count()) {
                throw new SteamNewsClient.FetchException("Steam 과거 공지 응답의 항목 수가 요청 상한을 초과했습니다.");
            }
            result.fetched = items.size();
            renew.run();
            String resolvedName = gameName;
            if (onDemand && (resolvedName == null || resolvedName.isBlank()) && catalog.needsOfficialName(appId)) {
                resolvedName = resolveOfficialName(appId);
            }
            var registration = catalog.registerGame(appId, resolvedName);
            var game = registration.game();
            result.gameId = game.getId();
            result.createdGame = registration.created();
            for (int i = 0; i < items.size(); i++) {
                renew.run();
                JsonNode item = items.get(i);
                var date = item.path("date");
                if (date.isIntegralNumber() && date.canConvertToLong() && date.asLong() > 0
                    && date.asLong() <= Instant.MAX.getEpochSecond()) {
                    long epoch = date.asLong();
                    if (page != null && page.endDate() != null && epoch > page.endDate()) continue;
                    long next = Math.max(1, epoch - 1);
                    if (result.nextEndDate == null || next < result.nextEndDate) result.nextEndDate = next;
                }
                try {
                    if (mapper.store(source, game, item).created()) result.saved++;
                    else result.duplicates++;
                } catch (RuntimeException error) {
                    if (error instanceof DataAccessException) result.pageFailed = true;
                    result.fail("AppID " + appId + " 항목 " + (i + 1) + ": " + itemError(error));
                }
            }
        } catch (IngestionLease.LeaseLostException lost) {
            throw lost;
        } catch (RuntimeException error) {
            result.pageFailed = true;
            result.fail("AppID " + appId + ": " + (error instanceof SteamNewsClient.FetchException
                ? error.getMessage() : "게임 수집 중 오류가 발생했습니다."));
        }
        return result;
    }

    private String resolveOfficialName(long appId) {
        try {
            return appDetails.fetchLocalizedName(appId).orElse(null);
        } catch (RuntimeException error) {
            logger.warn("AppID {}의 Steam 공식 게임명 조회 실패 ({})", appId, error.getClass().getSimpleName());
            return null;
        }
    }

    private static String itemError(RuntimeException error) {
        if (error instanceof DataAccessException) return "DB 저장 실패";
        if (error instanceof ApiException) return "글 저장 입력 검증 실패";
        return "뉴스 항목 형식 또는 정제 결과가 올바르지 않습니다.";
    }
}
