package com.gamenews.ingestion;

import com.gamenews.common.http.ExternalHttpSupport;
import com.gamenews.common.Limits;

import com.fasterxml.jackson.databind.*;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class SteamNewsClient implements SteamGateway {
    public static final URI ENDPOINT = URI.create("https://api.steampowered.com/ISteamNews/GetNewsForApp/v2/");
    private static final int MAX_NEWS_COUNT = 100;
    public static class FetchException extends RuntimeException {
        public FetchException(String message) { super(message); }
    }
    private final ObjectMapper json;
    private final SteamProperties properties;
    private final ExternalHttpSupport http;
    private final URI endpoint;

    @Autowired
    public SteamNewsClient(ObjectMapper json, SteamProperties properties, ExternalHttpSupport http) {
        this(json, properties, ENDPOINT, http);
    }
    SteamNewsClient(ObjectMapper json, SteamProperties properties, URI endpoint, ExternalHttpSupport http) {
        this.json = json;
        this.properties = properties;
        this.endpoint = endpoint;
        this.http = http;
    }
    SteamNewsClient(ObjectMapper json, SteamProperties properties, URI endpoint, ExternalHttpSupport.Pause pause) {
        this(json, properties, endpoint, new ExternalHttpSupport(properties.getTimeoutMs(), properties.getMaxRetries(),
            Limits.MAX_EXTERNAL_RESPONSE_BYTES, pause));
    }

    @Override public List<JsonNode> fetch(long appId) {
        return fetch(appId, properties.getCount(), null);
    }

    @Override public List<JsonNode> fetch(long appId, int count, Long endDateEpochSeconds) {
        return fetch(appId, count, endDateEpochSeconds, properties.getTimeoutMs(), properties.getMaxRetries());
    }

    @Override public List<JsonNode> fetchOnDemand(long appId) {
        return fetch(appId, properties.getCount(), null, Math.min(properties.getTimeoutMs(), 5000), 0);
    }

    @Override public List<JsonNode> fetchArchive(long appId, int count, Long endDateEpochSeconds) {
        return fetch(appId, count, endDateEpochSeconds, Math.min(properties.getTimeoutMs(), 5000), 0);
    }

    private List<JsonNode> fetch(long appId, int count, Long endDateEpochSeconds, int timeoutMs, int maxRetries) {
        if (count < 1 || count > MAX_NEWS_COUNT) {
            throw new IllegalArgumentException("Steam 뉴스 요청 건수는 1~100건이어야 합니다.");
        }
        if (endDateEpochSeconds != null && endDateEpochSeconds <= 0) {
            throw new IllegalArgumentException("Steam 뉴스 조회 종료 시각은 양의 유닉스 초여야 합니다.");
        }
        String endDateQuery = endDateEpochSeconds == null ? "" : "&enddate=" + endDateEpochSeconds;
        URI uri = URI.create(endpoint + "?appid=" + appId + "&count=" + count
            + "&maxlength=0&feeds=steam_community_announcements&format=json" + endDateQuery);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(timeoutMs))
            .header("Accept", "application/json").header("User-Agent", "GameLog-News/0.1").GET().build();
        HttpResponse<byte[]> response;
        try {
            response = http.send(request, () -> () -> {}, maxRetries, Limits.MAX_EXTERNAL_RESPONSE_BYTES);
        } catch (ExternalHttpSupport.FetchException error) {
            throw new FetchException(error.getMessage());
        }
        int status = response.statusCode();
        if (status != 200) throw new FetchException("Steam HTTP " + status);
        try {
            JsonNode parsed = json.readTree(response.body());
            if (parsed == null) throw new FetchException("Steam 응답 JSON이 비어 있습니다.");
            JsonNode root = parsed.path("appnews");
            JsonNode newsItems = root.path("newsitems");
            if (!root.path("appid").canConvertToLong() || root.path("appid").asLong() != appId || !newsItems.isArray()) {
                throw new FetchException("Steam 응답의 게임 번호 또는 뉴스 목록 형식이 올바르지 않습니다.");
            }
            if (newsItems.size() > Math.max(MAX_NEWS_COUNT, count)) {
                throw new FetchException("Steam 응답의 항목 수가 상한을 초과했습니다.");
            }
            var items = new ArrayList<JsonNode>();
            newsItems.forEach(items::add);
            return items;
        } catch (java.io.IOException error) {
            throw new FetchException("Steam 응답 JSON을 읽을 수 없습니다.");
        }
    }

}
