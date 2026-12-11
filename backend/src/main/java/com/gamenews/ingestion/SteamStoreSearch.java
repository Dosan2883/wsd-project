package com.gamenews.ingestion;

import com.gamenews.common.http.ExternalHttpSupport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.api.ApiException;
import com.gamenews.common.Limits;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class SteamStoreSearch {
    private static final int PAGE_SIZE = 25;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private final ExternalHttpSupport http;
    private final Semaphore requests = new Semaphore(4);
    private final ObjectMapper json;
    private final URI endpoint;

    public record StoreGame(long steamAppId, String name) {}
    public record StorePage(List<StoreGame> items, int page, int totalElements, boolean hasNext) {}

    @Autowired
    public SteamStoreSearch(ObjectMapper json, ExternalHttpSupport http) {
        this(json, URI.create("https://store.steampowered.com/search/results/"), http);
    }

    SteamStoreSearch(ObjectMapper json, URI endpoint) {
        this(json, endpoint, new ExternalHttpSupport((int) TIMEOUT.toMillis(), 0, 1024 * 1024));
    }

    SteamStoreSearch(ObjectMapper json, URI endpoint, ExternalHttpSupport http) {
        this.json = json;
        this.endpoint = endpoint;
        this.http = http;
    }

    public StorePage search(String query, int page) {
        return search(query, page, "ko");
    }

    public StorePage search(String query, int page, String language) {
        if (!requests.tryAcquire()) throw unavailable();
        try {
            int start = page * PAGE_SIZE;
            String term = URLEncoder.encode(query.strip(), StandardCharsets.UTF_8);
            String order = term.isEmpty() ? "&filter=topsellers" : "";
            if (language == null) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "언어는 ko 또는 en이어야 합니다.");
            String normalizedLanguage = language.toLowerCase(Locale.ROOT);
            if (!normalizedLanguage.equals("ko") && !normalizedLanguage.equals("en")) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "언어는 ko 또는 en이어야 합니다.");
            }
            String country = normalizedLanguage.equals("en") ? "us" : "kr";
            String steamLanguage = normalizedLanguage.equals("en") ? "english" : "koreana";
            var uri = URI.create(endpoint + "?category1=998&infinite=1&cc=" + country + "&l=" + steamLanguage + "&start="
                + start + "&count=" + PAGE_SIZE + "&term=" + term + order);
            var request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).header("Accept", "application/json").build();
            try {
                var response = http.send(request, () -> () -> {}, 0, 1024 * 1024);
                if (response.statusCode() != 200) throw unavailable();
                JsonNode result = json.readTree(response.body());
                if (result == null || !result.path("success").asBoolean(false)
                    || !result.path("results_html").isTextual() || !result.path("total_count").canConvertToInt()) {
                    throw unavailable();
                }
                int total = result.path("total_count").asInt();
                if (total < 0) throw unavailable();
                var games = parseGames(result.path("results_html").asText());
                return new StorePage(games, page, total, start + PAGE_SIZE < total);
            } catch (ExternalHttpSupport.FetchException | IOException error) {
                throw unavailable();
            }
        } finally {
            requests.release();
        }
    }

    private List<StoreGame> parseGames(String html) {
        var games = new LinkedHashMap<Long, StoreGame>();
        for (var row : Jsoup.parseBodyFragment(html).select("a.search_result_row[data-ds-appid]")) {
            String id = row.attr("data-ds-appid");
            if (!id.matches("[1-9][0-9]{0,9}") || !row.attr("data-ds-itemkey").equals("App_" + id)) continue;
            long appId = Long.parseLong(id);
            var title = row.selectFirst(".title");
            if (appId <= Limits.MAX_STEAM_APP_ID && title != null && !title.text().isBlank()) {
                games.putIfAbsent(appId, new StoreGame(appId, title.text()));
            }
            if (games.size() == PAGE_SIZE) break;
        }
        return List.copyOf(games.values());
    }

    private ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "STEAM_STORE_UNAVAILABLE", "Steam 게임 목록을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.");
    }
}
