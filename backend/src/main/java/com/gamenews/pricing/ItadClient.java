package com.gamenews.pricing;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.gamenews.ingestion.ExternalHttpSupport;
import com.gamenews.common.SafeUrls;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class ItadClient implements ItadGateway {
    private static final int MAX_BODY_BYTES = 4 * 1024 * 1024;
    private static final URI API_ROOT = URI.create("https://api.isthereanydeal.com/");
    private static final String STEAM_LOOKUP = "lookup/id/shop/61/v1";
    private static final String INVALID_QUOTE = "ITAD 가격 항목의 필수 정보가 올바르지 않습니다.";
    private static final Pattern CURRENCY_PATTERN = Pattern.compile("[A-Z]{3}");

    private final ObjectMapper json;
    private final ObjectReader reader;
    private final ItadProperties properties;
    private final ExternalHttpSupport http;

    @Autowired
    public ItadClient(ObjectMapper json, ItadProperties properties, ExternalHttpSupport http) {
        this.json = json;
        this.reader = json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,
            DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.properties = properties;
        this.http = http;
    }

    @Override
    public Map<Long, String> lookupSteamIds(List<Long> appIds) {
        return lookupSteamIds(appIds, properties.getTimeoutMs(), properties.getMaxRetries());
    }

    @Override
    public Map<Long, String> lookupSteamIds(List<Long> appIds, int timeoutMs) {
        return lookupSteamIds(appIds, Math.min(timeoutMs, properties.getTimeoutMs()), 0);
    }

    private Map<Long, String> lookupSteamIds(List<Long> appIds, int timeoutMs, int maxRetries) {
        if (appIds == null || appIds.stream().anyMatch(id -> id == null || id < 1 || id > 4294967295L)) {
            throw new ItadException("Steam 게임 번호가 올바르지 않습니다.");
        }
        var uniqueIds = appIds.stream().distinct().toList();
        Map<Long, String> result = new LinkedHashMap<>();
        for (int start = 0; start < uniqueIds.size(); start += MAX_BATCH_SIZE) {
            var batch = uniqueIds.subList(start, Math.min(uniqueIds.size(), start + MAX_BATCH_SIZE));
            var response = request(STEAM_LOOKUP, batch.stream().map(appId -> "app/" + appId).toList(), timeoutMs, maxRetries);
            if (!response.isObject()) throw new ItadException("ITAD 게임 매핑 응답 형식이 올바르지 않습니다.");
            for (Long appId : batch) {
                var value = response.path("app/" + appId);
                if (value.isNull() || value.isMissingNode()) continue;
                String id = ItadGateway.normalizeId(value.textValue());
                if (id == null) throw new ItadException("ITAD 게임 매핑 응답의 식별자가 올바르지 않습니다.");
                result.put(appId, id);
            }
        }
        return Map.copyOf(result);
    }

    @Override
    public Map<String, PriceResult> overview(List<String> itadIds, String country) {
        return overview(itadIds, country, properties.getTimeoutMs(), properties.getMaxRetries());
    }

    @Override
    public Map<String, PriceResult> overview(List<String> itadIds, String country, int timeoutMs) {
        return overview(itadIds, country, Math.min(timeoutMs, properties.getTimeoutMs()), 0);
    }

    private Map<String, PriceResult> overview(List<String> itadIds, String country, int timeoutMs, int maxRetries) {
        if (itadIds == null) throw new ItadException("ITAD 게임 식별자가 올바르지 않습니다.");
        var uniqueIds = itadIds.stream().map(ItadGateway::normalizeId).distinct().toList();
        if (uniqueIds.contains(null)) {
            throw new ItadException("ITAD 게임 식별자가 올바르지 않습니다.");
        }
        if (country == null || !properties.getAllowedCountries().contains(country)) {
            throw new ItadException("지원하지 않는 가격 조회 국가입니다.");
        }
        Map<String, PriceResult> result = new LinkedHashMap<>();
        String path = "games/overview/v2?country=" + country + "&vouchers=true";
        for (int start = 0; start < uniqueIds.size(); start += MAX_BATCH_SIZE) {
            var batch = uniqueIds.subList(start, Math.min(uniqueIds.size(), start + MAX_BATCH_SIZE));
            readPrices(request(path, batch, timeoutMs, maxRetries), Set.copyOf(batch), result);
        }
        return Map.copyOf(result);
    }

    private void readPrices(JsonNode response, Set<String> requested, Map<String, PriceResult> result) {
        var prices = response.path("prices");
        if (!prices.isArray()) throw new ItadException("ITAD 가격 개요 응답 형식이 올바르지 않습니다.");
        var seen = new HashSet<String>();
        for (JsonNode item : prices) {
            String id = ItadGateway.normalizeId(item.path("id").textValue());
            if (id == null) throw new ItadException("ITAD 가격 개요 응답의 식별자가 올바르지 않습니다.");
            if (!requested.contains(id)) continue;
            if (!seen.add(id)) {
                result.put(id, new PriceResult(null, "ITAD 가격 개요 응답에 같은 게임이 여러 번 포함되었습니다."));
                continue;
            }
            var current = item.path("current");
            if (current.isMissingNode() || current.isNull() || current.isContainerNode() && current.isEmpty()) continue;
            Quote quote = readQuote(current, item.path("lowest").path("price"));
            result.put(id, quote == null ? new PriceResult(null, INVALID_QUOTE) : new PriceResult(quote, null));
        }
    }

    private Quote readQuote(JsonNode current, JsonNode lowest) {
        var price = current.path("price");
        var regular = current.path("regular");
        BigDecimal amount = amount(price.path("amount"));
        BigDecimal regularAmount = amount(regular.path("amount"));
        String currency = currency(price.path("currency"));
        var regularCurrency = regular.path("currency");
        var cut = current.path("cut");
        var shop = current.path("shop");
        var shopId = shop.path("id");
        String shopName = text(shop.path("name"), 120);
        String url = dealUrl(current.path("url"));
        if (amount == null || regularAmount == null || currency == null
            || (!regularCurrency.isMissingNode() && !regularCurrency.isNull() && !currency.equals(currency(regularCurrency)))
            || !cut.isIntegralNumber() || !cut.canConvertToInt() || cut.intValue() < 0 || cut.intValue() > 100
            || !shopId.isIntegralNumber() || !shopId.canConvertToInt() || shopId.intValue() < 1 || shopName == null || url == null) {
            return null;
        }
        BigDecimal historicalLow = amount(lowest.path("amount"));
        String historicalCurrency = currency(lowest.path("currency"));
        if (historicalLow == null || historicalCurrency == null) {
            historicalLow = null;
            historicalCurrency = null;
        }
        return new Quote(amount, regularAmount, currency, cut.intValue(), shopId.intValue(), shopName, url,
            historicalLow, historicalCurrency);
    }

    private JsonNode request(String path, List<String> payload, int timeoutMs, int maxRetries) {
        if (!properties.isAvailable()) throw new ItadException("ITAD 동기화가 비활성화되었거나 인증 설정이 없습니다.");
        HttpResponse<byte[]> response;
        try {
            var request = HttpRequest.newBuilder(API_ROOT.resolve(path)).timeout(Duration.ofMillis(timeoutMs))
                .header("ITAD-API-Key", properties.getApiKey()).header("Accept", "application/json")
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload))).build();
            response = http.send(request, () -> () -> {}, maxRetries, MAX_BODY_BYTES);
        } catch (ExternalHttpSupport.FetchException error) {
            throw new ItadException(error.getMessage());
        } catch (IOException | IllegalArgumentException error) {
            throw new ItadException("ITAD 요청을 구성할 수 없습니다.");
        }
        if (response.statusCode() != 200) throw new ItadException("ITAD HTTP " + response.statusCode() + " 오류로 동기화에 실패했습니다.");
        try {
            JsonNode parsed = reader.readTree(response.body());
            if (parsed == null || parsed.isMissingNode() || parsed.isNull()) throw new ItadException("ITAD 응답 JSON이 비어 있습니다.");
            return parsed;
        } catch (IOException error) {
            throw new ItadException("ITAD 응답 JSON을 읽을 수 없습니다.");
        }
    }

    private static BigDecimal amount(JsonNode value) {
        if (!value.isNumber()) return null;
        BigDecimal decimal = value.decimalValue().stripTrailingZeros();
        return decimal.signum() >= 0 && decimal.scale() <= 2 && (long) decimal.precision() - decimal.scale() <= 10 ? decimal : null;
    }

    private static String currency(JsonNode value) {
        String text = value.textValue();
        return text != null && CURRENCY_PATTERN.matcher(text).matches() ? text : null;
    }

    private static String text(JsonNode value, int maxLength) {
        String text = value.textValue();
        return text != null && !text.isBlank() && text.length() <= maxLength && text.chars().noneMatch(Character::isISOControl) ? text : null;
    }

    private static String dealUrl(JsonNode value) {
        String text = text(value, 2048);
        return SafeUrls.https(text, 2048);
    }
}
