package com.gamenews.pricing;

import com.gamenews.common.concurrent.SingleFlight;
import com.gamenews.pricing.GamePriceSnapshot.Status;
import com.gamenews.pricing.ItadGateway.PriceResult;
import com.gamenews.pricing.ItadGateway.Quote;
import com.gamenews.pricing.ItadGateway.StoreOffer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Handles bounded, single-flight detail-price refreshes outside request transactions. */
@Service
class ItadOnDemandRefreshService {
    private static final Logger logger = LoggerFactory.getLogger(ItadOnDemandRefreshService.class);

    private static final int REFRESH_COOLDOWN_SECONDS = 60;

    private final ItadProperties properties;
    private final GamePriceSnapshotRepository snapshots;
    private final ItadGateway gateway;
    private final ItadPriceStore store;
    private final Executor refreshExecutor;
    private final Semaphore refreshSlots = new Semaphore(4);
    private final SingleFlight<ItadGameCountryKey, Void> refreshes = new SingleFlight<>();
    private final Map<ItadGameCountryKey, Instant> retryAfter = new HashMap<>();
    private final Object refreshState = new Object();

    ItadOnDemandRefreshService(ItadProperties properties, GamePriceSnapshotRepository snapshots, ItadGateway gateway,
                               ItadPriceStore store, @Qualifier("itadRefreshExecutor") Executor refreshExecutor) {
        this.properties = properties;
        this.snapshots = snapshots;
        this.gateway = gateway;
        this.store = store;
        this.refreshExecutor = refreshExecutor;
    }

    CompletableFuture<Void> start(ItadGameCountryKey key, ItadPriceSyncService.Target target, long deadline) {
        var flight = refreshes.join(key);
        if (!flight.owner()) return flight.future();
        synchronized (refreshState) {
            Instant now = Instant.now();
            if (now.isBefore(retryAfter.getOrDefault(key, Instant.MIN)) || !refreshSlots.tryAcquire()) {
                flight.complete(null);
                flight.close();
                return null;
            }
            retryAfter.values().removeIf(until -> !now.isBefore(until));
        }
        try {
            refreshExecutor.execute(() -> refresh(key, target, deadline, flight));
        } catch (RuntimeException | Error error) {
            flight.fail(error);
            finishRefresh(key, flight, true);
        }
        return flight.future();
    }

    private void refresh(ItadGameCountryKey key, ItadPriceSyncService.Target target, long deadline, SingleFlight<ItadGameCountryKey, Void>.Flight flight) {
        boolean backoff = true;
        try {
            Instant startedAt = Instant.now();
            var snapshot = findSnapshot(key);
            if (isFreshDetail(snapshot, startedAt)) {
                backoff = false;
                flight.complete(null);
                return;
            }

            String mapped = null;
            String id = target.cachedItadId();
            ItadPriceSyncService.Outcome result;
            try {
                if (id == null) {
                    mapped = ItadGateway.normalizeId(gateway.lookupSteamIds(List.of(target.steamAppId()), remainingMillis(deadline))
                        .get(target.steamAppId()));
                    id = mapped;
                }
                var quote = id == null ? null : gateway.prices(List.of(id), key.country(), remainingMillis(deadline)).get(id);
                result = ItadPriceSyncService.outcome(id, quote, false, false);
            } catch (ItadException error) {
                result = ItadPriceSyncService.outcome(id, null, id == null, id != null);
            }

            Instant now = Instant.now();
            var expires = result.status() == Status.FAILED ? now.plusSeconds(REFRESH_COOLDOWN_SECONDS)
                : now.plus(properties.getCacheTtlMinutes(), ChronoUnit.MINUTES);
            store.saveRefresh(key.gameId(), target.storedItadId(), mapped, key.country(), result.status(), result.quote(), result.offers(),
                now, expires, result.error(), startedAt, properties.getMaxStaleHours());
            backoff = result.status() != Status.AVAILABLE;
            flight.complete(null);
        } catch (Throwable error) {
            logger.warn("게임 {}의 ITAD 단건 가격 갱신 실패 ({})", key.gameId(), error.getClass().getSimpleName(), error);
            flight.fail(error);
            if (error instanceof Error fatal) throw fatal;
        } finally {
            finishRefresh(key, flight, backoff);
        }
    }

    private void finishRefresh(ItadGameCountryKey key, SingleFlight<ItadGameCountryKey, Void>.Flight flight, boolean backoff) {
        synchronized (refreshState) {
            if (backoff) retryAfter.put(key, Instant.now().plusSeconds(REFRESH_COOLDOWN_SECONDS));
            refreshSlots.release();
        }
        flight.close();
    }

    private GamePriceSnapshot findSnapshot(ItadGameCountryKey key) {
        return snapshots.findWithStorePrices(key.gameId(), key.country()).orElse(null);
    }

    private boolean isFreshDetail(GamePriceSnapshot snapshot, Instant now) {
        return snapshot != null && snapshot.getStatus() != Status.FAILED && now.isBefore(snapshot.getExpiresAt())
            && (snapshot.getStatus() != Status.AVAILABLE || !snapshot.storePrices().isEmpty());
    }

    private static int remainingMillis(long deadline) {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (remaining <= 0) throw new ItadException("ITAD 단건 요청 시간이 초과되었습니다.");
        return (int) remaining;
    }
}
