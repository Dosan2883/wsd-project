package com.gamenews.igdb;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.http.ExternalHttpSupport;
import com.sun.net.httpserver.*;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;

class IgdbClientTest {
    private HttpServer server;
    private ExecutorService executor;
    private URI endpoint;
    private IgdbProperties properties;
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger oauthCalls = new AtomicInteger();
    private final AtomicInteger gameCalls = new AtomicInteger();
    private final List<String> queries = new CopyOnWriteArrayList<>();
    private static final String MAPPING = "[{\"uid\":\"570\",\"game\":2963,\"external_game_source\":1,\"unknown\":true}]";

    @BeforeEach void start() throws IOException {
        properties = new IgdbProperties(); properties.setEnabled(true); properties.setClientId("test-client");
        properties.setClientSecret("test-secret"); properties.setTimeoutMs(1000); properties.setMaxRetries(0);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool(); server.setExecutor(executor);
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        server.createContext("/token", exchange -> {
            assertThat(exchange.getRequestMethod()).isEqualTo("POST");
            assertThat(exchange.getRequestHeaders().getFirst("Content-Type")).isEqualTo("application/x-www-form-urlencoded");
            assertThat(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                .contains("client_id=test-client", "client_secret=test-secret", "grant_type=client_credentials");
            int count = oauthCalls.incrementAndGet();
            respond(exchange, 200, "{\"access_token\":\"token-" + count + "\",\"expires_in\":3600,\"token_type\":\"bearer\",\"new_field\":true}");
        });
    }
    @AfterEach void stop() { server.stop(0); executor.shutdownNow(); }
    private ExternalHttpSupport http() { return new ExternalHttpSupport(properties.getTimeoutMs(), properties.getMaxRetries(), 4 * 1024 * 1024, millis -> {}); }
    private TwitchTokenProvider tokens(Clock clock) { return new TwitchTokenProvider(properties, json, endpoint.resolve("token"), clock, http()); }
    private IgdbClient client(TwitchTokenProvider tokens) {
        return new IgdbClient(json, properties, tokens, new IgdbRateLimiter(properties), endpoint, http());
    }
    private void games(String mapping, String details) {
        server.createContext("/external_games", exchange -> { queries.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); respond(exchange, 200, mapping); });
        server.createContext("/games", exchange -> { gameCalls.incrementAndGet(); queries.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)); respond(exchange, 200, details); });
        server.start();
    }
    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) { output.write(bytes); }
    }

    @Test void 토큰은캐시하고만료60초전에갱신한다() {
        server.start(); var clock = new MutableClock(); var tokens = tokens(clock);
        assertThat(tokens.accessToken()).isEqualTo("token-1");
        clock.now = clock.now.plusSeconds(3539);
        assertThat(tokens.accessToken()).isEqualTo("token-1"); assertThat(oauthCalls).hasValue(1);
        clock.now = clock.now.plusSeconds(1);
        assertThat(tokens.accessToken()).isEqualTo("token-2"); assertThat(oauthCalls).hasValue(2);
    }
    @Test void 오래된401은새로갱신된토큰을무효화하지않는다() {
        server.start(); var tokens = tokens(Clock.systemUTC());
        tokens.accessToken(); tokens.invalidate("token-1");
        assertThat(tokens.accessToken()).isEqualTo("token-2");
        tokens.invalidate("token-1"); assertThat(tokens.accessToken()).isEqualTo("token-2"); assertThat(oauthCalls).hasValue(2);
    }
    @Test void 비활성화와키누락은외부호출없이거절한다() {
        properties.setClientSecret(""); var client = client(tokens(Clock.systemUTC()));
        assertThat(client.available()).isFalse();
        assertThatThrownBy(() -> client.fetch(List.of(570L))).isInstanceOf(IgdbException.class).hasMessageNotContaining("test-secret");
        assertThat(oauthCalls).hasValue(0);
    }
    @Test void 인증401은한번만토큰을재발급하고같은요청을재시도한다() {
        var calls = new AtomicInteger();
        server.createContext("/external_games", exchange -> {
            int attempt = calls.incrementAndGet();
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo(attempt == 1 ? "Bearer token-1" : "Bearer token-2");
            respond(exchange, attempt == 1 ? 401 : 200, attempt == 1 ? "{}" : MAPPING);
        });
        server.createContext("/games", exchange -> respond(exchange, 200, "[{\"id\":2963}]")); server.start();
        assertThat(client(tokens(Clock.systemUTC())).fetch(List.of(570L))).containsKey(570L);
        assertThat(oauthCalls).hasValue(2); assertThat(calls).hasValue(2);
    }
    @Test void 계속되는401은두번째에서중단하고응답원문을노출하지않는다() {
        var calls = new AtomicInteger();
        server.createContext("/external_games", exchange -> { calls.incrementAndGet(); respond(exchange, 401, "test-secret token-2"); }); server.start();
        assertThatThrownBy(() -> client(tokens(Clock.systemUTC())).fetch(List.of(570L)))
            .isInstanceOf(IgdbException.class).hasMessageContaining("401")
            .hasMessageNotContaining("test-secret").hasMessageNotContaining("token-2");
        assertThat(oauthCalls).hasValue(2); assertThat(calls).hasValue(2);
    }
    @Test void 동명검색없이Steam번호로매핑하고빈항목과모호한매핑을제외한다() {
        games("[{\"uid\":\"570\",\"game\":2963,\"external_game_source\":1},{\"uid\":\"730\",\"game\":10,\"external_game_source\":1},"
            + "{\"uid\":\"730\",\"game\":11,\"external_game_source\":1}]", "[{\"id\":2963,\"unknown\":true}]");
        var result = client(tokens(Clock.systemUTC())).fetch(List.of(570L, 730L, 578080L));
        assertThat(result.keySet()).containsExactly(570L);
        assertThat(result.get(570L).summary()).isNull(); assertThat(result.get(570L).genres()).isEmpty();
        assertThat(queries.getFirst()).contains("external_game_source = 1", "\"570\"", "\"730\"").doesNotContain("search ");
    }
    @Test void 회사역할을합치고공식HTTPS링크와커버만허용한다() {
        games(MAPPING, """
            [{"id":2963,"summary":"게임 소개","first_release_date":1360022400,"cover":{"image_id":"co1234"},
              "genres":[{"name":"전략"}],"platforms":[{"name":"PC"}],
              "websites":[{"url":"javascript:alert(1)","type":{"type":"official"}},{"url":"https://game.example/","type":{"type":"official"}}],
              "involved_companies":[
                {"developer":true,"company":{"id":5,"name":"개발사","websites":[{"url":"https://company.example/","type":{"type":"official"}}]}},
                {"publisher":true,"company":{"id":5}}]}]
            """);
        var value = client(tokens(Clock.systemUTC())).fetch(List.of(570L)).get(570L);
        assertThat(value.officialUrl()).isEqualTo("https://game.example/"); assertThat(value.coverImageId()).isEqualTo("co1234");
        assertThat(value.genres()).containsExactly("전략"); assertThat(value.companies()).hasSize(1);
        assertThat(value.companies().getFirst().developer()).isTrue(); assertThat(value.companies().getFirst().publisher()).isTrue();
        assertThat(value.companies().getFirst().websiteUrl()).isEqualTo("https://company.example/");
    }
    @Test void 누락된게임상세는미매핑으로오인하지않고실패한다() {
        games(MAPPING, "[]");
        assertThatThrownBy(() -> client(tokens(Clock.systemUTC())).fetch(List.of(570L))).hasMessageContaining("게임 상세");
    }
    @Test void 긴요청제한안내는후속동기화도보류한다() {
        var calls = new AtomicInteger();
        server.createContext("/external_games", exchange -> {
            calls.incrementAndGet(); exchange.getResponseHeaders().set("Retry-After", "120"); respond(exchange, 429, "test-secret");
        }); server.start(); var client = client(tokens(Clock.systemUTC()));
        assertThatThrownBy(() -> client.fetch(List.of(570L))).hasMessageContaining("429").hasMessageNotContaining("test-secret");
        assertThatThrownBy(() -> client.fetch(List.of(570L))).hasMessageContaining("요청 제한"); assertThat(calls).hasValue(1);
    }
    @Test void 일시적서버오류는최대2회만재시도한다() {
        properties.setMaxRetries(2); var calls = new AtomicInteger();
        server.createContext("/external_games", exchange -> { calls.incrementAndGet(); respond(exchange, 503, "test-secret"); }); server.start();
        assertThatThrownBy(() -> client(tokens(Clock.systemUTC())).fetch(List.of(570L))).hasMessageContaining("503").hasMessageNotContaining("test-secret");
        assertThat(calls).hasValue(3);
    }
    @Test void 리다이렉트는따라가지않는다() {
        var target = new AtomicInteger();
        server.createContext("/external_games", exchange -> { exchange.getResponseHeaders().set("Location", endpoint.resolve("redirected").toString()); respond(exchange, 302, "{}"); });
        server.createContext("/redirected", exchange -> { target.incrementAndGet(); respond(exchange, 200, MAPPING); }); server.start();
        assertThatThrownBy(() -> client(tokens(Clock.systemUTC())).fetch(List.of(570L))).hasMessageContaining("302"); assertThat(target).hasValue(0);
    }
    @Test void 응답이4MB를넘으면수신을중단한다() {
        server.createContext("/external_games", exchange -> {
            try { respond(exchange, 200, "a".repeat(4 * 1024 * 1024 + 1)); }
            catch (IOException ignored) { exchange.close(); }
        }); server.start();
        assertThatThrownBy(() -> client(tokens(Clock.systemUTC())).fetch(List.of(570L))).isInstanceOf(IgdbException.class).hasMessageContaining("응답 수신");
    }
    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-07T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
