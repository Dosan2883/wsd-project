package com.gamenews.igdb;

import com.fasterxml.jackson.databind.*;
import com.gamenews.common.http.ExternalHttpSupport;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.assertj.core.api.Assertions.*;

/** 실제 응답 수집은 개발자가 명시적으로 활성화한 실행에서만 수행한다. */
@EnabledIfEnvironmentVariable(named = "IGDB_LIVE_TEST", matches = "true")
class LiveIgdbClientTest {
    @Test void 기본5종의실제매핑과회사정보를확인하고인증정보없는픽스처를기록한다() throws Exception {
        var properties = new IgdbProperties(); properties.setEnabled(true);
        properties.setClientId(System.getenv("IGDB_CLIENT_ID")); properties.setClientSecret(System.getenv("IGDB_CLIENT_SECRET"));
        assertThat(properties.available()).as("서버 환경변수에 Twitch 앱 인증 정보를 설정해야 합니다.").isTrue();
        var json = new ObjectMapper();
        var responses = new ArrayList<Map<String, Object>>();
        var tokens = new TwitchTokenProvider(properties, json);
        var client = new IgdbClient(json, properties, tokens, new IgdbRateLimiter(properties), IgdbClient.ENDPOINT,
            new ExternalHttpSupport(properties.getTimeoutMs(), properties.getMaxRetries(), 4 * 1024 * 1024),
            (path, body) -> responses.add(Map.of("endpoint", path, "body", body)));
        var steamIds = List.of(730L, 570L, 578080L, 1245620L, 1086940L);
        var actual = client.fetch(steamIds);
        assertThat(actual.keySet()).containsExactlyInAnyOrderElementsOf(steamIds);
        for (var item : actual.values()) {
            assertThat(item.igdbId()).isPositive(); assertThat(item.companies()).isNotEmpty();
        }
        // OAuth 응답, 요청 헤더와 비밀키는 픽스처에 포함하지 않는다.
        Path directory = Path.of("src/test/resources/fixtures/igdb/live"); Files.createDirectories(directory);
        json.writerWithDefaultPrettyPrinter().writeValue(directory.resolve("responses.json").toFile(), responses);
        json.writerWithDefaultPrettyPrinter().writeValue(directory.resolve("provenance.json").toFile(), Map.of(
            "capturedAt", Instant.now().toString(), "source", IgdbClient.ENDPOINT.toString(), "steamAppIds", steamIds,
            "description", "개발자가 IGDB_LIVE_TEST=true로 실행하여 받은 실제 IGDB 응답입니다. OAuth 응답은 저장하지 않았습니다."));
    }
}
