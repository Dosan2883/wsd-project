package com.gamenews.pricing;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface ItadGateway {
    int MAX_BATCH_SIZE = 200;

    record Quote(BigDecimal currentPrice, BigDecimal regularPrice, String currency, int discountPercent,
                 int shopId, String shopName, String dealUrl, BigDecimal historicalLow, String historicalLowCurrency) {}

    record PriceResult(Quote quote, String error) {}

    Map<Long, String> lookupSteamIds(List<Long> appIds);

    Map<String, PriceResult> overview(List<String> itadIds, String country);

    Map<Long, String> lookupSteamIds(List<Long> appIds, int timeoutMs);

    Map<String, PriceResult> overview(List<String> itadIds, String country, int timeoutMs);

    static String normalizeId(String value) {
        if (value == null || value.length() != 36) return null;
        try {
            String normalized = UUID.fromString(value).toString();
            return normalized.equalsIgnoreCase(value) ? normalized : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
