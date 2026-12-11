package com.gamenews.pricing;

import com.gamenews.common.api.ApiException;
import com.gamenews.games.GameRepository;
import com.gamenews.pricing.GamePriceSnapshot.Status;
import com.gamenews.pricing.ItadGateway.StoreOffer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads cached ITAD prices and assembles API views; refresh work lives in its own service. */
@Service
class ItadPriceQueryService {
    private static final int REFRESH_TIMEOUT_MS = 5000;

    private final ItadProperties properties;
    private final GameRepository games;
    private final GamePriceSnapshotRepository snapshots;
    private final ItadPriceStore store;
    private final ItadOnDemandRefreshService refreshes;

    ItadPriceQueryService(ItadProperties properties, GameRepository games, GamePriceSnapshotRepository snapshots,
                          ItadPriceStore store, ItadOnDemandRefreshService refreshes) {
        this.properties = properties;
        this.games = games;
        this.snapshots = snapshots;
        this.store = store;
        this.refreshes = refreshes;
    }

    ItadPriceService.PriceCountries countries() {
        var countries = properties.getAllowedCountries().stream().map(code -> new ItadPriceService.PriceCountry(code, properties.currencyFor(code))).toList();
        return new ItadPriceService.PriceCountries(properties.isAvailable(), properties.getDefaultCountry(), countries);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    ItadPriceService.PriceView read(long gameId, String requestedCountry) {
        String country = country(requestedCountry);
        var target = games.findById(gameId).map(ItadPriceSyncService.Target::from).orElseThrow(ItadPriceQueryService::gameNotFound);
        if (!properties.isAvailable()) return empty(gameId, country, Status.UNMAPPED.name(), null, false, false);

        var key = new ItadGameCountryKey(gameId, country);
        var snapshot = findSnapshot(key);
        Instant now = Instant.now();
        if (isFreshDetail(snapshot, now)) return view(gameId, country, snapshot, now, true, 0);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REFRESH_TIMEOUT_MS);
        var refresh = refreshes.start(key, target, deadline);
        if (refresh != null) {
            try {
                refresh.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                snapshot = findSnapshot(key);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException ignored) {
                // 가격 갱신이 끝나지 않아도 현재 표시 가능한 캐시를 반환한다.
            }
        }
        return view(gameId, country, snapshot, Instant.now(), true, 0);
    }

    @Transactional(readOnly = true)
    Map<Long, ItadPriceService.PriceView> readBatch(Collection<Long> gameIds, String requestedCountry) {
        String country = country(requestedCountry);
        var result = new HashMap<Long, ItadPriceService.PriceView>();
        if (gameIds.isEmpty()) return result;
        boolean enabled = properties.isAvailable();
        for (Long id : gameIds) result.put(id, empty(id, country, Status.UNMAPPED.name(), null, false, enabled));
        if (!enabled) return result;
        Instant now = Instant.now();
        var cached = snapshots.findByGameIdInAndCountryCode(gameIds, country);
        var snapshotIds = cached.stream().filter(snapshot -> snapshot.getStatus() == Status.AVAILABLE)
            .map(GamePriceSnapshot::getId).filter(Objects::nonNull).toList();
        var counts = new HashMap<Long, Integer>();
        if (!snapshotIds.isEmpty()) {
            for (var count : snapshots.countStorePrices(snapshotIds)) counts.put(count.getSnapshotId(), Math.toIntExact(count.getOfferCount()));
        }
        for (var snapshot : cached) {
            result.put(snapshot.gameId(), view(snapshot.gameId(), country, snapshot, now, false, counts.getOrDefault(snapshot.getId(), 0)));
        }
        return result;
    }

    String resolveCountry(String requested) {
        return country(requested);
    }

    private GamePriceSnapshot findSnapshot(ItadGameCountryKey key) {
        return snapshots.findWithStorePrices(key.gameId(), key.country()).orElse(null);
    }

    private boolean isFreshDetail(GamePriceSnapshot snapshot, Instant now) {
        return snapshot != null && snapshot.getStatus() != Status.FAILED && now.isBefore(snapshot.getExpiresAt())
            && (snapshot.getStatus() != Status.AVAILABLE || !snapshot.storePrices().isEmpty());
    }

    private ItadPriceService.PriceView view(long gameId, String country, GamePriceSnapshot snapshot, Instant now,
                                            boolean includeOffers, int offerCount) {
        if (snapshot == null) return empty(gameId, country, Status.UNMAPPED.name(), null, false, true);
        var fetchedAt = snapshot.getFetchedAt();
        var status = snapshot.getStatus();
        boolean stale = status != Status.FAILED && !now.isBefore(snapshot.getExpiresAt());
        if (status != Status.FAILED && !now.isBefore(fetchedAt.plus(properties.getMaxStaleHours(), ChronoUnit.HOURS))) {
            return empty(gameId, country, "EXPIRED", fetchedAt, true, true);
        }
        if (status != Status.AVAILABLE) return empty(gameId, country, status.name(), fetchedAt, stale, true);
        List<StoreOffer> offers = includeOffers ? store.offers(snapshot) : List.of();
        return new ItadPriceService.PriceView(gameId, country, status.name(), snapshot.getCurrentPrice(), snapshot.getRegularPrice(),
            snapshot.getCurrency(), snapshot.getDiscountPercent(), snapshot.getShopName(), snapshot.getDealUrl(),
            snapshot.getHistoricalLow(), snapshot.getHistoricalLowCurrency(), fetchedAt, stale, true,
            includeOffers ? offers.size() : offerCount, offers);
    }

    private String country(String requested) {
        String selected = requested == null ? properties.getDefaultCountry() : requested.strip().toUpperCase(Locale.ROOT);
        if (!properties.getAllowedCountries().contains(selected)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_PRICE_COUNTRY", "지원하지 않는 가격 조회 국가입니다.");
        }
        return selected;
    }

    private static ItadPriceService.PriceView empty(long id, String country, String status, Instant fetchedAt, boolean stale, boolean enabled) {
        return new ItadPriceService.PriceView(id, country, status, null, null, null, null, null, null, null, null,
            fetchedAt, stale, enabled, 0, List.of());
    }

    private static ApiException gameNotFound() {
        return ApiException.gameNotFound();
    }
}
