package com.gamenews.igdb;

import com.gamenews.games.GameRepository;

import com.gamenews.games.Game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 노션 3.7에 따라 사람이 실행하고 결과를 판정할 통합 테스트다. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:igdb-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class IgdbIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired GameRepository games;
    @Autowired SourceRepository sources;
    @Autowired ArticleRepository articles;
    @Autowired ArticleStore store;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired JdbcTemplate jdbc;
    @Autowired IgdbSyncService sync;
    @MockitoBean IgdbGateway gateway;
    private Game game;
    private Source source;
    private String admin, member;

    @BeforeEach void prepare() throws Exception {
        clean();
        when(gateway.available()).thenReturn(true);
        when(gateway.fetch(anyList())).thenReturn(Map.of());
        game = games.saveAndFlush(new Game("등록된 게임", 570L));
        source = sources.saveAndFlush(new Source("igdb-test", "게임 공지"));
        String hash = passwords.encode("test-password-123");
        admin = login("igdb-admin@example.com", UserAccount.Role.ADMIN, hash);
        member = login("igdb-member@example.com", UserAccount.Role.USER, hash);
    }

    @AfterEach void cleanup() { clean(); }

    private void clean() {
        for (String table : List.of("moderation_actions", "reports", "article_likes", "game_bookmarks", "comments",
            "articles", "ingestion_runs", "game_companies", "companies", "games", "sources", "users")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private String login(String email, UserAccount.Role role, String hash) throws Exception {
        users.saveAndFlush(new UserAccount(email, hash, role));
        return body(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("email", email, "password", "test-password-123"))))
            .andExpect(status().isOk()).andReturn()).path("accessToken").asText();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private String detailPath() { return "/api/games/" + game.getId(); }
    private String syncPath() { return "/api/admin/games/" + game.getId() + "/sync-igdb"; }

    private IgdbGateway.Metadata metadata() {
        return new IgdbGateway.Metadata(2963, "게임 소개", LocalDate.of(2013, 7, 9), "co_test",
            List.of("전략", "액션"), List.of("PC"), "https://example.com/game",
            List.of(new IgdbGateway.CompanyData(100, "개발 및 배급 회사", "회사 소개", "https://example.com/company", true, true, false),
                new IgdbGateway.CompanyData(101, "지원 회사", null, null, false, false, true)), "Portal");
    }

    private void syncSuccessfully() throws Exception {
        when(gateway.fetch(List.of(570L))).thenReturn(Map.of(570L, metadata()));
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.synced").value(1));
    }

    @Test void 비회원상세조회는외부호출없이기본정보를반환한다() throws Exception {
        mvc.perform(get(detailPath())).andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(game.getId())).andExpect(jsonPath("$.name").value("등록된 게임"))
            .andExpect(jsonPath("$.steamAppId").value(570)).andExpect(jsonPath("$.syncStatus").value("PENDING"))
            .andExpect(jsonPath("$.genres").isEmpty()).andExpect(jsonPath("$.developers").isEmpty())
            .andExpect(jsonPath("$.latestNews").isEmpty());
        mvc.perform(get("/api/games/999999999")).andExpect(status().isNotFound());
        verify(gateway, never()).fetch(anyList());
    }

    @Test void 동기화는회사역할을정규화하고최근공개뉴스다섯건만반환한다() throws Exception {
        for (int i = 0; i < 7; i++) {
            store.store(new ArticleStore.Draft(source.getId(), game.getId(), "news-" + i, "뉴스 " + i,
                "공지 본문", "https://example.com/news/" + i, Instant.parse("2026-12-01T00:00:00Z").plusSeconds(i),
                "공지 본문", null, null, Article.BodyFormat.PLAIN));
        }
        Long hiddenId = store.store(new ArticleStore.Draft(source.getId(), game.getId(), "hidden", "숨김 기사",
            "숨긴 본문", "https://example.com/hidden", Instant.parse("2026-12-02T00:00:00Z"), "숨긴 본문", null, null,
            Article.BodyFormat.PLAIN)).id();
        var hidden = articles.findById(hiddenId).orElseThrow();
        hidden.setStatus(Article.Status.HIDDEN); articles.saveAndFlush(hidden);
        syncSuccessfully();
        mvc.perform(get(detailPath())).andExpect(status().isOk())
            .andExpect(jsonPath("$.igdbId").value(2963)).andExpect(jsonPath("$.syncStatus").value("SYNCED"))
            .andExpect(jsonPath("$.summary").value("게임 소개")).andExpect(jsonPath("$.releaseDate").value("2013-07-09"))
            .andExpect(jsonPath("$.coverUrl").value("https://images.igdb.com/igdb/image/upload/t_cover_big/co_test.jpg"))
            .andExpect(jsonPath("$.genres[0]").value("전략")).andExpect(jsonPath("$.platforms[0]").value("PC"))
            .andExpect(jsonPath("$.developers[0].name").value("개발 및 배급 회사"))
            .andExpect(jsonPath("$.publishers[0].name").value("개발 및 배급 회사"))
            .andExpect(jsonPath("$.developers[0].websiteUrl").value("https://example.com/company"))
            .andExpect(jsonPath("$.supporting[0].name").value("지원 회사"))
            .andExpect(jsonPath("$.latestNews.length()").value(5)).andExpect(jsonPath("$.latestNews[0].title").value("뉴스 6"))
            .andExpect(jsonPath("$.latestNews[4].title").value("뉴스 2"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM companies", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_companies", Integer.class)).isEqualTo(2);
        syncSuccessfully();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_companies", Integer.class)).isEqualTo(2);
    }

    @Test void 두게임이같은회사에연결되어도회사는한번만저장한다() throws Exception {
        games.saveAndFlush(new Game("다른 등록 게임", 730L));
        var other = new IgdbGateway.Metadata(1372, "다른 게임 소개", null, null, List.of(), List.of(), null, metadata().companies(), null);
        when(gateway.fetch(anyList())).thenReturn(Map.of(570L, metadata(), 730L, other));
        mvc.perform(post("/api/admin/games/sync-igdb").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.synced").value(2));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM companies", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_companies", Integer.class)).isEqualTo(4);
    }

    @Test void 매핑결과가없으면제목으로추측하지않고미연결로보류한다() throws Exception {
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.unmapped").value(1)).andExpect(jsonPath("$.synced").value(0));
        mvc.perform(get(detailPath())).andExpect(status().isOk())
            .andExpect(jsonPath("$.syncStatus").value("UNMAPPED")).andExpect(jsonPath("$.igdbId").isEmpty());
        verify(gateway).fetch(List.of(570L));
    }

    @Test void 서로다른Steam게임에같은IGDB번호가반환되면자동연결하지않는다() throws Exception {
        Game other = games.saveAndFlush(new Game("동명 에디션", 730L));
        when(gateway.fetch(anyList())).thenReturn(Map.of(570L, metadata(), 730L, metadata()));
        mvc.perform(post("/api/admin/games/sync-igdb").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.unmapped").value(2)).andExpect(jsonPath("$.synced").value(0));
        for (Long id : List.of(game.getId(), other.getId())) {
            mvc.perform(get("/api/games/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.syncStatus").value("UNMAPPED")).andExpect(jsonPath("$.igdbId").isEmpty());
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_companies", Integer.class)).isZero();
    }

    @Test void 외부조회는DB트랜잭션밖에서수행한다() throws Exception {
        when(gateway.fetch(anyList())).thenAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return Map.of(570L, metadata());
        });
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.synced").value(1));
    }

    @Test void 등록게임중요청한대상을골라누락되거나오래된정보를갱신한다() {
        Instant now = Instant.now();
        game.syncIgdb(2963, "Recently Updated", "최근 소개", null, null, "[]", "[]", null, now);
        games.saveAndFlush(game);
        var stale = new Game("오래된 게임 정보", 730L);
        stale.syncIgdb(1372, null, "과거 소개", null, null, "[]", "[]", null, now.minus(8, ChronoUnit.DAYS));
        games.saveAndFlush(stale);
        var failed = new Game("정보 수집 실패", 440L);
        failed.markIgdbFailed("이전 요청 실패");
        games.saveAndFlush(failed);
        var unmapped = new Game("아직 연결되지 않은 게임", 620L);
        unmapped.markIgdbUnmapped();
        games.saveAndFlush(unmapped);
        games.saveAndFlush(new Game("요청 범위 밖의 게임", 400L));

        var result = sync.syncTargets(List.of(game.getId(), stale.getId(), failed.getId(), unmapped.getId(), stale.getId()), true);

        assertThat(result.total()).isEqualTo(3);
        assertThat(result.unmapped()).isEqualTo(3);
        verify(gateway).fetch(List.of(730L, 440L, 620L));
        verify(gateway, times(1)).fetch(anyList());
        assertThat(games.findById(game.getId()).orElseThrow().getSummary()).isEqualTo("최근 소개");

        assertThat(sync.syncTargets(List.of(game.getId()), false).total()).isEqualTo(1);
        verify(gateway).fetch(List.of(570L));
    }

    @Test void 지정한게임을스무건씩나누어DB트랜잭션밖에서조회한다() {
        var gameIds = new ArrayList<Long>();
        var appIds = new ArrayList<Long>();
        for (long appId = 1000; appId < 1021; appId++) {
            appIds.add(appId);
            gameIds.add(games.saveAndFlush(new Game("게임 " + appId, appId)).getId());
        }
        when(gateway.fetch(anyList())).thenAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return Map.of();
        });

        assertThat(sync.syncTargets(gameIds, true).unmapped()).isEqualTo(21);

        var calls = inOrder(gateway);
        calls.verify(gateway).fetch(appIds.subList(0, 20));
        calls.verify(gateway).fetch(appIds.subList(20, 21));
        verify(gateway, times(2)).fetch(anyList());
    }

    @Test void 선택메타데이터가없어도게임기본정보와빈목록을반환한다() throws Exception {
        when(gateway.fetch(anyList())).thenReturn(Map.of(570L,
            new IgdbGateway.Metadata(2963, null, null, null, List.of(), List.of(), null, List.of(), null)));
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.synced").value(1));
        mvc.perform(get(detailPath())).andExpect(status().isOk())
            .andExpect(jsonPath("$.name").value("등록된 게임")).andExpect(jsonPath("$.summary").isEmpty())
            .andExpect(jsonPath("$.coverUrl").isEmpty()).andExpect(jsonPath("$.genres").isEmpty())
            .andExpect(jsonPath("$.developers").isEmpty()).andExpect(jsonPath("$.publishers").isEmpty());
    }

    @Test void 재동기화실패는기존정상정보와회사관계및갱신일시를보존한다() throws Exception {
        syncSuccessfully();
        String syncedAt = body(mvc.perform(get(detailPath())).andReturn()).path("syncedAt").asText();
        when(gateway.fetch(anyList())).thenThrow(new IgdbException("외부 응답에 포함된 비밀값: sensitive-token"));
        var failed = mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.failed").value(1)).andReturn();
        assertThat(failed.getResponse().getContentAsString()).doesNotContain("sensitive-token");
        mvc.perform(get(detailPath())).andExpect(status().isOk())
            .andExpect(jsonPath("$.syncStatus").value("SYNCED")).andExpect(jsonPath("$.summary").value("게임 소개"))
            .andExpect(jsonPath("$.syncedAt").value(syncedAt))
            .andExpect(jsonPath("$.developers[0].name").value("개발 및 배급 회사"));
        assertThat(jdbc.queryForObject("SELECT igdb_error_summary FROM games WHERE id = ?", String.class, game.getId()))
            .isNotBlank().doesNotContain("sensitive-token");
    }

    @Test void 최초동기화실패후에도공개게임과뉴스조회는가능하다() throws Exception {
        when(gateway.fetch(anyList())).thenThrow(new IgdbException("외부 게임 정보 요청에 실패했습니다."));
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.failed").value(1));
        mvc.perform(get(detailPath())).andExpect(status().isOk()).andExpect(jsonPath("$.syncStatus").value("FAILED"));
        mvc.perform(get("/api/articles")).andExpect(status().isOk());
    }

    @Test void 회사저장이실패하면게임정보와관계변경을함께롤백한다() throws Exception {
        syncSuccessfully();
        jdbc.execute("ALTER TABLE companies ADD CONSTRAINT reject_igdb_company_for_test CHECK (name <> '저장거절')");
        try {
            var invalid = new IgdbGateway.Metadata(2963, "저장되어서는 안 되는 새 소개", null, null, List.of(), List.of(), null,
                List.of(new IgdbGateway.CompanyData(100, "저장거절", null, null, true, false, false)), null);
            when(gateway.fetch(anyList())).thenReturn(Map.of(570L, invalid));
            mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.failed").value(1));
            mvc.perform(get(detailPath())).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").value("게임 소개")).andExpect(jsonPath("$.releaseDate").value("2013-07-09"))
                .andExpect(jsonPath("$.developers[0].name").value("개발 및 배급 회사"))
                .andExpect(jsonPath("$.supporting[0].name").value("지원 회사"));
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_companies", Integer.class)).isEqualTo(2);
        } finally {
            jdbc.execute("ALTER TABLE companies DROP CONSTRAINT reject_igdb_company_for_test");
        }
    }

    @Test void 비회원일반회원정지관리자는동기화를실행할수없다() throws Exception {
        for (String path : List.of(syncPath(), "/api/admin/games/sync-igdb")) {
            mvc.perform(post(path)).andExpect(status().isUnauthorized());
            mvc.perform(post(path).header("Authorization", "Bearer " + member)).andExpect(status().isForbidden());
        }
        var account = users.findByEmail("igdb-admin@example.com").orElseThrow();
        account.suspend("관리자 정지 테스트"); users.saveAndFlush(account);
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        verify(gateway, never()).fetch(anyList());
    }

    @Test void 기능비활성은503이고없는게임동기화는404다() throws Exception {
        mvc.perform(post("/api/admin/games/999999999/sync-igdb").header("Authorization", "Bearer " + admin))
            .andExpect(status().isNotFound());
        when(gateway.available()).thenReturn(false);
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin)).andExpect(status().isServiceUnavailable());
        mvc.perform(post("/api/admin/games/sync-igdb").header("Authorization", "Bearer " + admin))
            .andExpect(status().isServiceUnavailable());
        mvc.perform(get(detailPath())).andExpect(status().isOk());
        verify(gateway, never()).fetch(anyList());
    }

    @Test void 전체동기화중단건요청은409로거절하고락을해제한다() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(gateway.fetch(anyList())).thenAnswer(invocation -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("테스트 동기화 대기시간 초과");
            return Map.of(570L, metadata());
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = executor.submit(() -> mvc.perform(post("/api/admin/games/sync-igdb")
                .header("Authorization", "Bearer " + admin)).andReturn().getResponse().getStatus());
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin)).andExpect(status().isConflict());
                mvc.perform(get(detailPath())).andExpect(status().isOk());
            } finally { release.countDown(); }
            assertThat(pending.get(10, TimeUnit.SECONDS)).isEqualTo(200);
        }
        mvc.perform(post(syncPath()).header("Authorization", "Bearer " + admin)).andExpect(status().isOk());
    }
}
