package com.gamenews.pricing;

import com.gamenews.pricing.ItadGateway.StoreOffer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Stable API facade for ITAD query and synchronization use cases. */
@Service
public class ItadPriceService {
    public record PriceView(long gameId, String country, String status, BigDecimal currentPrice, BigDecimal regularPrice,
                            String currency, Integer discountPercent, String shopName, String dealUrl,
                            BigDecimal historicalLow, String historicalLowCurrency, Instant fetchedAt, boolean stale, boolean enabled,
                            int offerCount, List<StoreOffer> offers) {}
    public record SyncResult(int total, int available, int noListing, int unmapped, int failed) {}
    public record PriceCountry(String code, String currency) {}
    public record PriceCountries(boolean enabled, String defaultCountry, List<PriceCountry> countries) {}

    private final ItadPriceQueryService queries;
    private final ItadPriceSyncService synchronization;

    ItadPriceService(ItadPriceQueryService queries, ItadPriceSyncService synchronization) {
        this.queries = queries;
        this.synchronization = synchronization;
    }

    public PriceCountries countries() {
        return queries.countries();
    }

    public PriceView read(long gameId, String requestedCountry) {
        return queries.read(gameId, requestedCountry);
    }

    public Map<Long, PriceView> readBatch(Collection<Long> gameIds, String requestedCountry) {
        return queries.readBatch(gameIds, requestedCountry);
    }

    public SyncResult syncAll(String requestedCountry) {
        return synchronization.syncAll(requestedCountry);
    }

    public SyncResult syncTargets(Collection<Long> gameIds, String requestedCountry, boolean skipFresh) {
        return synchronization.syncTargets(gameIds, requestedCountry, skipFresh);
    }

    public SyncResult syncOne(long gameId, String requestedCountry) {
        return synchronization.syncOne(gameId, requestedCountry);
    }

    public String resolveCountry(String requested) {
        return queries.resolveCountry(requested);
    }
}
