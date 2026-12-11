package com.gamenews.igdb;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.http.ExternalHttpSupport;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class TwitchTokenProvider {
    public static final URI ENDPOINT = URI.create("https://id.twitch.tv/oauth2/token");
    private final IgdbProperties properties;
    private final ObjectMapper json;
    private final ExternalHttpSupport http;
    private final URI endpoint;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();
    private String token;
    private Instant expiresAt = Instant.EPOCH;

    public TwitchTokenProvider(IgdbProperties properties, ObjectMapper json) {
        this(properties, json, ENDPOINT, Clock.systemUTC(), new ExternalHttpSupport(properties.getTimeoutMs(), properties.getMaxRetries(), 2 * 1024 * 1024));
    }
    @Autowired
    public TwitchTokenProvider(IgdbProperties properties, ObjectMapper json, ExternalHttpSupport http) {
        this(properties, json, ENDPOINT, Clock.systemUTC(), http);
    }
    TwitchTokenProvider(IgdbProperties properties, ObjectMapper json, URI endpoint, Clock clock, ExternalHttpSupport http) {
        this.properties = properties;
        this.json = json;
        this.endpoint = endpoint;
        this.clock = clock;
        this.http = http;
    }
    public String accessToken() {
        if (!properties.available()) throw new IgdbException("IGDB 동기화가 비활성화되었거나 인증 설정이 없습니다.");
        lock.lock();
        try {
            if (token != null && clock.instant().isBefore(expiresAt)) return token;
            String form = "client_id=" + encode(properties.getClientId()) + "&client_secret=" + encode(properties.getClientSecret())
                + "&grant_type=client_credentials";
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofMillis(properties.getTimeoutMs()))
                .header("Accept", "application/json").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8)).build();
            var response = http.send(request, () -> () -> {}, properties.getMaxRetries(), 2 * 1024 * 1024);
            if (response.statusCode() != 200) throw new IgdbException("Twitch 인증에 실패했습니다. 서버 인증 설정을 확인해 주세요.");
            try {
                var body = json.readTree(response.body());
                if (body == null || !body.path("access_token").isTextual() || !body.path("expires_in").isIntegralNumber()
                    || !body.path("expires_in").canConvertToLong() || body.path("expires_in").asLong() <= 0
                    || !body.path("access_token").asText().matches("[A-Za-z0-9._~+/=-]{1,2048}")) {
                    throw new IgdbException("Twitch 인증 응답 형식이 올바르지 않습니다.");
                }
                long expiresIn = Math.min(body.path("expires_in").asLong(), Duration.ofDays(365).toSeconds());
                token = body.path("access_token").asText();
                expiresAt = clock.instant().plusSeconds(Math.max(0, expiresIn - 60));
                return token;
            } catch (java.io.IOException error) { throw new IgdbException("Twitch 인증 응답을 읽을 수 없습니다."); }
        } catch (ExternalHttpSupport.FetchException error) {
            throw new IgdbException("Twitch 인증 서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.");
        } finally { lock.unlock(); }
    }
    public void invalidate(String rejectedToken) {
        lock.lock();
        try {
            if (token != null && token.equals(rejectedToken)) { token = null; expiresAt = Instant.EPOCH; }
        } finally { lock.unlock(); }
    }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
