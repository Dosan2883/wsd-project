package com.gamenews.ingestion;

import com.gamenews.common.api.ApiException;

import com.gamenews.games.GameRepository;

import com.gamenews.games.Game;

import com.fasterxml.jackson.databind.*;
import com.gamenews.articles.*;
import com.gamenews.auth.*;
import com.gamenews.games.GameMetadataEnrichmentService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"ingestion.steam.enabled=true", "ingestion.steam.scheduling-enabled=false",
    "spring.datasource.url=jdbc:h2:mem:ingestion-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
class IngestionIntegrationTest {
    @MockitoBean SteamGateway client;
    @MockitoBean SteamAppDetailsClient appDetails;
    @MockitoBean GameMetadataEnrichmentService metadata;
    @Autowired SteamIngestionService service;
    @Autowired SteamCatalog catalog;
    @Autowired IngestionRunRepository runs;
    @Autowired ArticleRepository articles;
    @Autowired SourceRepository sources;
    @Autowired GameRepository games;
    @Autowired ArticleStore articleStore;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    @Autowired IngestionLease lease;
    @Autowired JdbcTemplate jdbc;
    @Autowired SteamProperties properties;

    @BeforeEach void setup() throws Exception {
        clean(); catalog.prepare();
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return fixture(call.getArgument(0));
        }).when(client).fetch(anyLong());
    }
    void clean() { runs.deleteAll(); articles.deleteAll(); games.deleteAll(); sources.deleteAll(); users.deleteAll(); }
    @AfterEach void cleanup() { properties.setEnabled(true); clean(); }
    List<JsonNode> fixture(long appId) throws Exception {
        try (var input = getClass().getResourceAsStream("/fixtures/steam/" + appId + ".json")) {
            var items = new ArrayList<JsonNode>(); json.readTree(input).path("appnews").path("newsitems").forEach(items::add); return items;
        }
    }

    JsonNode announcement(long appId) {
        return announcement(appId, "20261119001", 1795000000);
    }

    JsonNode announcement(long appId, String gid, long publishedEpochSeconds) {
        return json.createObjectNode().put("appid", appId).put("gid", gid).put("date", publishedEpochSeconds)
            .put("title", "선택한 게임 업데이트").put("contents", "[b]새 소식[/b]")
            .put("feedname", "steam_community_announcements").put("url", "https://store.steampowered.com/news/app/" + appId);
    }
    String token(UserAccount.Role role) throws Exception {
        users.deleteAll(); users.saveAndFlush(new UserAccount("operator@example.com", passwords.encode("test-password-123"), role));
        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"operator@example.com\",\"password\":\"test-password-123\"}"))
            .andExpect(status().isOk()).andReturn();
        return json.readTree(response.getResponse().getContentAsString()).path("accessToken").asText();
    }

    @Test void 다섯게임25건을정제해자동공개하고반복수집시중복만기록한다() {
        var first = service.collect(IngestionRun.Trigger.MANUAL);
        assertThat(first.status()).isEqualTo(IngestionRun.Status.SUCCESS);
        assertThat(first.fetchedCount()).isEqualTo(25); assertThat(first.savedCount()).isEqualTo(25); assertThat(first.failedCount()).isZero();
        var second = service.collect(IngestionRun.Trigger.SCHEDULED);
        assertThat(second.savedCount()).isZero(); assertThat(second.duplicateCount()).isEqualTo(25);
        assertThat(articles.count()).isEqualTo(25); assertThat(runs.count()).isEqualTo(2);
        assertThat(articles.findAll()).allMatch(article -> article.getStatus() == Article.Status.PUBLISHED);
        assertThat(articles.findAll()).anyMatch(article -> article.getThumbnailUrl() != null);
    }

    @Test void 모든게임의최신페이지를확인한뒤과거뉴스로목표건수를채운다() {
        long newest = 1_795_000_000L;
        long firstAppId = SteamCatalog.GAMES.getFirst().appId();
        for (var seed : SteamCatalog.GAMES) {
            long appId = seed.appId();
            when(client.fetch(appId, 10, null)).thenReturn(List.of(announcement(appId, appId + "1", newest)));
        }
        var olderNews = new ArrayList<JsonNode>();
        for (int index = 0; index < 5; index++) {
            olderNews.add(announcement(firstAppId, Long.toString(firstAppId * 10 + index + 2), newest - index - 1));
        }
        when(client.fetch(firstAppId, 10, newest - 1)).thenReturn(olderNews);

        var progress = new ArrayList<Long>();
        var first = service.collectUpTo(IngestionRun.Trigger.MANUAL, 10, progress::add);

        assertThat(first.run().status()).isEqualTo(IngestionRun.Status.SUCCESS);
        assertThat(first.run().savedCount()).isEqualTo(10);
        assertThat(first.publishedCount()).isEqualTo(10);
        assertThat(first.collectedGameIds()).containsExactlyInAnyOrderElementsOf(catalog.allGames().stream().map(Game::getId).toList());
        assertThat(progress).containsSubsequence(0L, 5L, 10L);
        var order = inOrder(client);
        for (var seed : SteamCatalog.GAMES) order.verify(client).fetch(seed.appId(), 10, null);
        order.verify(client).fetch(firstAppId, 10, newest - 1);

        clearInvocations(client);
        var scheduled = service.collectUpTo(IngestionRun.Trigger.SCHEDULED, 10);

        assertThat(scheduled.run().savedCount()).isZero();
        assertThat(scheduled.run().duplicateCount()).isEqualTo(5);
        assertThat(scheduled.publishedCount()).isEqualTo(10);
        verify(client, times(5)).fetch(anyLong(), eq(10), isNull());
        verifyNoMoreInteractions(client);
    }

    @Test void 기존Steam본문재정제는숨김과게임분류를보존하고다른출처에영향이없다() {
        var steam = catalog.source();
        var otherSource = sources.saveAndFlush(new Source("other-news", "다른 뉴스 출처"));
        var originalGame = catalog.game(570);
        var correctedGame = catalog.game(730);
        String gid = "20261119001";
        String legacyBody = "[img src=\"{STEAM_CLAN_LOC_IMAGE}/42/patch.png\"] [video id=\"123\"][/video] [/*] 공지 본문";
        String url = "https://store.steampowered.com/news/app/570";
        var publishedAt = Instant.ofEpochSecond(1_795_000_000L);

        var steamId = articleStore.store(new ArticleStore.Draft(steam.getId(), originalGame.getId(), gid,
            "기존 Steam 공지", legacyBody, url, publishedAt, legacyBody, null, null, Article.BodyFormat.PLAIN)).id();
        var otherId = articleStore.store(new ArticleStore.Draft(otherSource.getId(), originalGame.getId(), gid,
            "다른 출처의 공지", legacyBody, url, publishedAt, legacyBody, null, null, Article.BodyFormat.PLAIN)).id();
        var hidden = articles.findById(steamId).orElseThrow();
        hidden.setStatus(Article.Status.HIDDEN);
        hidden.setGame(correctedGame);
        long version = articles.saveAndFlush(hidden).getVersion();
        var otherBefore = articles.findById(otherId).orElseThrow();
        doReturn(List.of()).when(client).fetch(anyLong(), anyInt(), nullable(Long.class));
        when(client.fetch(570, 10, null)).thenReturn(List.of(announcement(570, gid, 1L)));

        var collected = service.collectUpTo(IngestionRun.Trigger.MANUAL, 10);

        assertThat(collected.run().duplicateCount()).isEqualTo(1);
        assertThat(collected.run().savedCount()).isZero();
        assertThat(collected.publishedCount()).isEqualTo(1);
        var repaired = articles.findById(steamId).orElseThrow();
        assertThat(repaired.getStatus()).isEqualTo(Article.Status.HIDDEN);
        assertThat(repaired.getGame().getId()).isEqualTo(correctedGame.getId());
        assertThat(repaired.getTitle()).isEqualTo("기존 Steam 공지");
        assertThat(repaired.getPublishedAt()).isEqualTo(publishedAt);
        assertThat(repaired.getBody()).isEqualTo("공지 본문");
        assertThat(repaired.getExcerpt()).isEqualTo("공지 본문");
        assertThat(repaired.getThumbnailUrl()).isEqualTo("https://clan.fastly.steamstatic.com/images/42/patch.png");
        // 평문 보정과 BBCode 백필은 각각 버전을 올리고 관리자 상태는 그대로 보존한다.
        assertThat(repaired.getVersion()).isEqualTo(version + 2);
        assertThat(repaired.getBodyFormat()).isEqualTo(Article.BodyFormat.STEAM_BBCODE);
        assertThat(repaired.getBodyBbcode()).isEqualTo("[b]새 소식[/b]");
        var untouched = articles.findById(otherId).orElseThrow();
        assertThat(untouched.getBody()).isEqualTo(legacyBody);
        assertThat(untouched.getVersion()).isEqualTo(otherBefore.getVersion());
    }

    @Test void 비회원이새게임을선택하면저장된뉴스와드롭다운이갱신되고정기수집에도포함된다() throws Exception {
        long appId = 781030;
        var items = List.of(announcement(appId));
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return items;
        }).when(client).fetchOnDemand(appId);
        doReturn(items).when(client).fetch(appId);
        when(appDetails.fetchLocalizedName(appId)).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return Optional.of("DK Online");
        });

        mvc.perform(get("/api/articles").param("steamAppId", Long.toString(appId)).param("gameName", "위조된 이름"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
            assertThat(articles.count()).isEqualTo(1));
        var registered = games.findBySteamAppId(appId).orElseThrow();
        mvc.perform(get("/api/articles").param("gameId", registered.getId().toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].excerpt").value("새 소식"))
            .andExpect(jsonPath("$.items[0].game.name").value("DK Online"));
        mvc.perform(get("/api/games")).andExpect(jsonPath("$[?(@.steamAppId == 781030)].name").value("DK Online"));
        mvc.perform(get("/api/articles").param("gameId", registered.getId().toString()).param("q", "업데이트"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        verify(client, times(1)).fetchOnDemand(appId);
        verify(appDetails, times(1)).fetchLocalizedName(appId);
        verify(metadata, timeout(5000).times(1)).syncTargets(List.of(registered.getId()), true);
        assertThat(articles.count()).isEqualTo(1);

        var scheduled = service.collect(IngestionRun.Trigger.SCHEDULED);
        assertThat(scheduled.savedCount()).isEqualTo(25);
        assertThat(scheduled.duplicateCount()).isEqualTo(1);
        verify(client).fetch(appId);
    }

    @Test void 신규게임명조회실패시임시이름으로수집을계속한다() throws Exception {
        long appId = 781031;
        doReturn(List.of(announcement(appId))).when(client).fetchOnDemand(appId);
        when(appDetails.fetchLocalizedName(appId)).thenThrow(new com.gamenews.common.http.ExternalHttpSupport.FetchException("timeout"));

        mvc.perform(get("/api/articles").param("steamAppId", Long.toString(appId)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
            assertThat(articles.count()).isEqualTo(1));
        var registered = games.findBySteamAppId(appId).orElseThrow();
        assertThat(registered.getName()).isEqualTo("Steam 게임 781031");
        verify(metadata, timeout(5000).times(1)).syncTargets(List.of(registered.getId()), true);
    }

    @Test void 빈공지와Steam장애시조회가성공하고저장된기사는계속보인다() throws Exception {
        long empty = 1172470;
        doReturn(List.of()).when(client).fetchOnDemand(empty);
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/articles").param("steamAppId", Long.toString(empty)).param("gameName", "Apex Legends"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        }
        verify(client).fetchOnDemand(empty);

        long outage = 413150;
        var savedGame = catalog.game(outage, "Stardew Valley");
        articleStore.store(new ArticleStore.Draft(catalog.source().getId(), savedGame.getId(), "existing",
            "이미 저장된 공지", "이미 저장된 본문", "https://store.steampowered.com/news/app/413150", Instant.now(),
            "이미 저장된 본문", null, null, Article.BodyFormat.PLAIN));
        doThrow(new SteamNewsClient.FetchException("Steam HTTP 503")).when(client).fetchOnDemand(outage);
        mvc.perform(get("/api/articles").param("gameId", savedGame.getId().toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].title").value("이미 저장된 공지"));
        verify(client).fetchOnDemand(outage);
    }

    @Test void 같은게임동시조회는즉시응답하고한번만비동기로수집한다() throws Exception {
        long appId = 440;
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("테스트 수집 대기 시간 초과");
            return List.of(announcement(appId));
        }).when(client).fetchOnDemand(appId);
        Callable<Void> load = () -> {
            mvc.perform(get("/api/articles").param("steamAppId", Long.toString(appId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
            return null;
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(load);
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                var second = executor.submit(load);
                second.get(5, TimeUnit.SECONDS);
                release.countDown();
            } finally { release.countDown(); }
            first.get(5, TimeUnit.SECONDS);
        }
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(articles.count()).isEqualTo(1));
        verify(client).fetchOnDemand(appId);
        mvc.perform(get("/api/articles").param("steamAppId", Long.toString(appId)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test void 과거뉴스는커서를전진시키고숨김기사의상태와분류를보존하며요청을제한한다() throws Exception {
        long appId = 990001;
        var source = catalog.prepare();
        var game = catalog.game(appId, "보관 게임");
        var correctedGame = catalog.game(appId + 1, "수정된 분류");
        long duplicateEpoch = 1_795_000_000L;
        var existing = articleStore.store(new ArticleStore.Draft(source.getId(), game.getId(), "20261119001",
            "기존 공지", "기존 본문", "https://example.com/archive-duplicate", Instant.ofEpochSecond(duplicateEpoch),
            "기존 발췌", null, null, Article.BodyFormat.PLAIN));
        var hidden = articles.findById(existing.id()).orElseThrow();
        hidden.setStatus(Article.Status.HIDDEN);
        hidden.setGame(correctedGame);
        articles.saveAndFlush(hidden);

        long requestedCursor = duplicateEpoch + 1000;
        games.advanceArchiveCursor(game.getId(), requestedCursor, Instant.now());
        doReturn(List.of(announcement(appId, "20261119001", duplicateEpoch),
            announcement(appId, "20261119002", duplicateEpoch - 100)))
            .when(client).fetchArchive(appId, 20, requestedCursor);

        String member = token(UserAccount.Role.USER);
        mvc.perform(post("/api/games/" + game.getId() + "/news/archive").header("Authorization", "Bearer " + member))
            .andExpect(status().isOk()).andExpect(jsonPath("$.fetchedCount").value(2))
            .andExpect(jsonPath("$.savedCount").value(1)).andExpect(jsonPath("$.duplicateCount").value(1))
            .andExpect(jsonPath("$.exhausted").value(false));
        var updated = games.findById(game.getId()).orElseThrow();
        assertThat(updated.getArchiveCursorEpoch()).isEqualTo(duplicateEpoch - 101);
        assertThat(articles.findById(existing.id()).orElseThrow().getStatus()).isEqualTo(Article.Status.HIDDEN);
        assertThat(articles.findById(existing.id()).orElseThrow().getGame().getId()).isEqualTo(correctedGame.getId());

        mvc.perform(post("/api/games/" + game.getId() + "/news/archive").header("Authorization", "Bearer " + member))
            .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("ARCHIVE_RATE_LIMITED"));
        verify(client, times(1)).fetchArchive(appId, 20, requestedCursor);
    }

    @Test void 아카이브는활성회원만사용하고빈페이지에서소진상태를기록한다() throws Exception {
        long appId = 990101;
        var game = catalog.game(appId, "과거 공지가 없는 게임");
        String path = "/api/games/" + game.getId() + "/news/archive";
        mvc.perform(post(path)).andExpect(status().isUnauthorized());

        String suspended = token(UserAccount.Role.USER);
        var account = users.findByEmail("operator@example.com").orElseThrow();
        account.suspend("정지 사용자 권한 확인");
        users.saveAndFlush(account);
        mvc.perform(post(path).header("Authorization", "Bearer " + suspended)).andExpect(status().isForbidden());

        String member = token(UserAccount.Role.USER);
        doReturn(List.of()).when(client).fetchArchive(appId, 20, null);
        mvc.perform(post(path).header("Authorization", "Bearer " + member))
            .andExpect(status().isOk()).andExpect(jsonPath("$.savedCount").value(0))
            .andExpect(jsonPath("$.exhausted").value(true));
        assertThat(games.findById(game.getId()).orElseThrow().isArchiveExhausted()).isTrue();
        verify(client, times(1)).fetchArchive(appId, 20, null);
    }

    @Test void 같은게임의동시과거수집은하나의Steam요청으로합쳐진다() throws Exception {
        long appId = 990201;
        var game = catalog.game(appId, "동시 보관 게임");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("아카이브 테스트 대기 시간 초과");
            return List.of(announcement(appId, "20261119003", 1_795_000_000L));
        }).when(client).fetchArchive(appId, 20, null);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.collectOlderForGame(game.getId(), 20));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> service.collectOlderForGame(game.getId(), 20));
            try {
                assertThatThrownBy(() -> second.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                release.countDown();
            }
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(first.get(5, TimeUnit.SECONDS));
        }
        verify(client, times(1)).fetchArchive(appId, 20, null);
        assertThat(articles.countByGameIdAndStatus(game.getId(), Article.Status.PUBLISHED)).isEqualTo(1);
    }

    @Test void 숨김과수정된게임분류를재수집이덮어쓰지않는다() throws Exception {
        service.collect(IngestionRun.Trigger.MANUAL);
        var source = sources.findByCode("steam").orElseThrow();
        String gid = fixture(570).getFirst().path("gid").asText();
        var original = articles.findBySourceIdAndExternalId(source.getId(), gid).orElseThrow();
        var correctedGame = catalog.game(730);
        original.setStatus(Article.Status.HIDDEN); original.setGame(correctedGame); original = articles.saveAndFlush(original);
        long version = original.getVersion();
        var result = service.collect(IngestionRun.Trigger.MANUAL);
        var preserved = articles.findById(original.getId()).orElseThrow();
        assertThat(preserved.getStatus()).isEqualTo(Article.Status.HIDDEN);
        assertThat(preserved.getGame().getId()).isEqualTo(correctedGame.getId());
        assertThat(preserved.getVersion()).isEqualTo(version);
        assertThat(result.savedCount()).isZero(); assertThat(result.duplicateCount()).isEqualTo(25);
    }
    @Test void 일부항목오류와게임통신오류가다른게임저장을막지않는다() throws Exception {
        var malformed = fixture(570);
        ((com.fasterxml.jackson.databind.node.ObjectNode) malformed.getFirst()).remove("title");
        when(client.fetch(570)).thenReturn(malformed);
        when(client.fetch(730)).thenThrow(new SteamNewsClient.FetchException("Steam HTTP 503"));
        var result = service.collect(IngestionRun.Trigger.MANUAL);
        assertThat(result.status()).isEqualTo(IngestionRun.Status.PARTIAL);
        assertThat(result.fetchedCount()).isEqualTo(20); assertThat(result.savedCount()).isEqualTo(19);
        assertThat(result.failedCount()).isEqualTo(2); assertThat(result.errorSummary()).contains("570", "730", "503");
    }
    @Test void 모든게임실패도종료시각과실패이력을남긴다() {
        doThrow(new SteamNewsClient.FetchException("Steam 요청 시간이 초과되었습니다.")).when(client).fetch(anyLong());
        var result = service.collect(IngestionRun.Trigger.MANUAL);
        assertThat(result.status()).isEqualTo(IngestionRun.Status.FAILED); assertThat(result.failedCount()).isEqualTo(5);
        assertThat(result.finishedAt()).isNotNull(); assertThat(articles.count()).isZero(); assertThat(runs.count()).isEqualTo(1);
    }
    @Test void 동시실행은한번만허용하고뒤요청을409로거절한다() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        doAnswer(call -> { entered.countDown(); release.await(5, TimeUnit.SECONDS); return fixture(call.getArgument(0)); }).when(client).fetch(anyLong());
        try (var executor = Executors.newSingleThreadExecutor()) {
            var active = executor.submit(() -> service.collect(IngestionRun.Trigger.SCHEDULED));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> service.collect(IngestionRun.Trigger.MANUAL)).isInstanceOfSatisfying(ApiException.class,
                    error -> assertThat(error.status().value()).isEqualTo(409));
                assertThat(runs.count()).isEqualTo(1);
            } finally { release.countDown(); }
            assertThat(active.get(10, TimeUnit.SECONDS).savedCount()).isEqualTo(25);
        }
    }
    @Test void 만료된실행권을회수하고중단된이력을실패로종결한다() {
        var source = catalog.prepare(); assertThat(lease.acquire(source.getId(), "old-owner")).isTrue();
        var interrupted = runs.saveAndFlush(new IngestionRun(source, IngestionRun.Trigger.SCHEDULED));
        jdbc.update("UPDATE sources SET ingestion_lease_until=? WHERE id=?", Timestamp.from(Instant.now().minusSeconds(1)), source.getId());
        var result = service.collect(IngestionRun.Trigger.MANUAL);
        assertThat(result.status()).isEqualTo(IngestionRun.Status.SUCCESS);
        assertThat(runs.findById(interrupted.getId()).orElseThrow().getStatus()).isEqualTo(IngestionRun.Status.FAILED);
    }
    @Test void 비활성출처와수집비활성설정은외부요청을하지않는다() {
        var source = catalog.prepare(); source.setActive(false); sources.saveAndFlush(source);
        assertThatThrownBy(() -> service.collect(IngestionRun.Trigger.MANUAL)).isInstanceOf(ApiException.class);
        properties.setEnabled(false);
        assertThatThrownBy(() -> service.collect(IngestionRun.Trigger.MANUAL)).isInstanceOf(ApiException.class);
        service.collectForApp(105600);
        verifyNoInteractions(client); assertThat(runs.count()).isZero();
    }
    @Test void 관리자만수집과이력조회가가능하고요청마다현재상태를검사한다() throws Exception {
        for (String method : List.of("GET", "POST")) {
            mvc.perform(request(org.springframework.http.HttpMethod.valueOf(method), "/api/admin/ingestions")).andExpect(status().isUnauthorized());
        }
        String regular = token(UserAccount.Role.USER);
        mvc.perform(post("/api/admin/ingestions").header("Authorization", "Bearer " + regular)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/ingestions").header("Authorization", "Bearer " + regular)).andExpect(status().isForbidden());
        String admin = token(UserAccount.Role.ADMIN);
        mvc.perform(post("/api/admin/ingestions").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.savedCount").value(25)).andExpect(jsonPath("$.status").value("SUCCESS"));
        mvc.perform(get("/api/admin/ingestions").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].savedCount").value(25));
        mvc.perform(get("/api/admin/ingestions?size=51").header("Authorization", "Bearer " + admin)).andExpect(status().isBadRequest());
        var suspended = users.findByEmail("operator@example.com").orElseThrow(); suspended.suspend("운영 정책 위반"); users.saveAndFlush(suspended);
        mvc.perform(post("/api/admin/ingestions").header("Authorization", "Bearer " + admin)).andExpect(status().isForbidden());
    }
    @Test void 뉴스버전충돌은기존관리자상태를보호한다() {
        service.collect(IngestionRun.Trigger.MANUAL);
        Long id = articles.findAll().getFirst().getId();
        var first = articles.findById(id).orElseThrow(); var second = articles.findById(id).orElseThrow();
        first.setStatus(Article.Status.HIDDEN); articles.saveAndFlush(first);
        second.setGame(catalog.game(570));
        assertThatThrownBy(() -> articles.saveAndFlush(second)).isInstanceOf(org.springframework.dao.OptimisticLockingFailureException.class);
    }
}
