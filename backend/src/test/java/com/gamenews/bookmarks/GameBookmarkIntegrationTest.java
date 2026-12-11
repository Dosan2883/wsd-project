package com.gamenews.bookmarks;

import com.gamenews.games.GameRepository;

import com.gamenews.games.Game;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import com.gamenews.pricing.ItadGateway;
import com.gamenews.pricing.ItadProperties;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 테스트·빌드 실행과 완료 판정은 고도화 계획에 따라 개발자가 직접 수행한다. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:game-bookmarks;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "integration.itad.enabled=true", "integration.itad.api-key=local-test-key", "integration.itad.scheduling-enabled=false"
})
@AutoConfigureMockMvc
class GameBookmarkIntegrationTest {
    private static final String PASSWORD = "test-password-123";
    private static final Instant NEWS_TIME = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant SAVED_TIME = Instant.parse("2026-12-02T00:00:00Z");
    private static final String COVER = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/570/header.jpg";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired GameRepository games;
    @Autowired SourceRepository sources;
    @Autowired ArticleRepository articles;
    @Autowired ArticleStore store;
    @Autowired ItadProperties priceProperties;
    @MockitoBean ItadGateway gateway;

    private Game game, other;
    private Source source;
    private UserAccount first, second;
    private String token, otherToken;

    @BeforeEach void prepare() throws Exception {
        for (String table : List.of("moderation_actions", "reports", "article_likes", "game_bookmarks", "comments",
            "articles", "ingestion_runs", "game_companies", "companies", "game_price_snapshots", "games", "sources", "users")) {
            jdbc.update("DELETE FROM " + table);
        }
        source = sources.saveAndFlush(new Source("game-bookmark-test", "즐겨찾기 테스트 출처"));
        game = new Game("관심 게임", 570L);
        game.syncSteamMetadata("게임 소개", LocalDate.of(2020, 1, 2), "[\"액션\"]", "[\"Windows\"]", null, COVER,
            "https://example.com/game", "[]", "[]", NEWS_TIME);
        game = games.saveAndFlush(game);
        other = games.saveAndFlush(new Game("다른 게임", 730L));
        String hash = passwords.encode(PASSWORD);
        first = users.saveAndFlush(new UserAccount("bookmark-first@example.com", hash, UserAccount.Role.USER));
        second = users.saveAndFlush(new UserAccount("bookmark-second@example.com", hash, UserAccount.Role.USER));
        token = login(first.getEmail());
        otherToken = login(second.getEmail());
    }

    @Test void 추가와해제는멱등이고사용자별로분리되며기존저장시각을보존한다() throws Exception {
        mvc.perform(as(put(bookmark(game)), token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.gameId").value(game.getId())).andExpect(jsonPath("$.bookmarked").value(true));
        jdbc.update("UPDATE game_bookmarks SET created_at = ? WHERE user_id = ? AND game_id = ?",
            Timestamp.from(SAVED_TIME), first.getId(), game.getId());
        mvc.perform(as(put(bookmark(game)), token)).andExpect(status().isOk()).andExpect(jsonPath("$.bookmarked").value(true));
        mvc.perform(as(put(bookmark(game)), otherToken)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_bookmarks WHERE game_id = ?", Long.class, game.getId())).isEqualTo(2);
        mvc.perform(as(get("/api/me/bookmarks"), token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].bookmarkedAt").value(SAVED_TIME.toString()));

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(as(delete(bookmark(game)), token)).andExpect(status().isOk()).andExpect(jsonPath("$.bookmarked").value(false));
        }
        mvc.perform(as(get("/api/me/bookmarks"), token)).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(as(get("/api/me/bookmarks"), otherToken)).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test void 동시추가요청은모두성공하고게임한건만저장한다() throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            Callable<Integer> add = () -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return mvc.perform(as(put(bookmark(game)), token)).andReturn().getResponse().getStatus();
            };
            var one = executor.submit(add);
            var two = executor.submit(add);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(one.get(15, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(two.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_bookmarks WHERE user_id = ? AND game_id = ?",
            Long.class, first.getId(), game.getId())).isEqualTo(1);
    }

    @Test void 비회원과정지회원은쓰기목록및관심게임필터에접근할수없다() throws Exception {
        for (var request : List.of(put(bookmark(game)), delete(bookmark(game)), get("/api/me/bookmarks"),
            get("/api/articles").param("onlyBookmarkedGames", "true"))) {
            mvc.perform(request).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        first.suspend("즐겨찾기 정지 테스트");
        users.saveAndFlush(first);
        for (var request : List.of(put(bookmark(game)), delete(bookmark(game)), get("/api/me/bookmarks"),
            get("/api/articles").param("onlyBookmarkedGames", "true"))) {
            mvc.perform(as(request, token)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM game_bookmarks", Long.class)).isZero();
        mvc.perform(get("/api/articles").param("onlyBookmarkedGames", "false")).andExpect(status().isOk());
    }

    @Test void 없는게임은추가와해제모두404이며잘못된페이지와국가를거절한다() throws Exception {
        for (var request : List.of(put("/api/games/999999999/bookmark"), delete("/api/games/999999999/bookmark"))) {
            mvc.perform(as(request, token)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("GAME_NOT_FOUND"));
        }
        for (String query : List.of("page=-1", "size=0", "size=51", "page=1000001", "country=ZZ")) {
            mvc.perform(as(get("/api/me/bookmarks?" + query), token)).andExpect(status().isBadRequest());
        }
        mvc.perform(as(get("/api/me/bookmarks"), token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.totalPages").value(0));
        verifyNoInteractions(gateway);
    }

    @Test void 마이페이지는게임정보공개뉴스수국가별캐시가격을저장순으로반환한다() throws Exception {
        news("public", "공개 관심 뉴스", game, false);
        news("hidden", "숨긴 관심 뉴스", game, true);
        cachedPrice(game, "KR", "KRW", 12000, 24000);
        cachedPrice(game, "US", "USD", 10, 20);
        mvc.perform(as(put(bookmark(game)), token)).andExpect(status().isOk());
        mvc.perform(as(put(bookmark(other)), token)).andExpect(status().isOk());
        // 같은 시각이면 뒤에 생성된 ID가 먼저 오도록 명시적으로 고정한다.
        jdbc.update("UPDATE game_bookmarks SET created_at = ? WHERE user_id = ?", Timestamp.from(SAVED_TIME), first.getId());
        mvc.perform(as(get("/api/me/bookmarks").param("size", "1"), token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].gameId").value(other.getId())).andExpect(jsonPath("$.totalElements").value(2))
            .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.items[0].price.currentPrice").doesNotExist());
        mvc.perform(as(get("/api/me/bookmarks").param("size", "1").param("page", "1"), token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].gameId").value(game.getId())).andExpect(jsonPath("$.items[0].name").value("관심 게임"))
            .andExpect(jsonPath("$.items[0].steamAppId").value(570)).andExpect(jsonPath("$.items[0].coverUrl").value(COVER))
            .andExpect(jsonPath("$.items[0].genres[0]").value("액션")).andExpect(jsonPath("$.items[0].releaseDate").value("2020-01-02"))
            .andExpect(jsonPath("$.items[0].publishedArticleCount").value(1)).andExpect(jsonPath("$.items[0].price.currentPrice").value(12000))
            .andExpect(jsonPath("$.items[0].price.currency").value("KRW")).andExpect(jsonPath("$.items[0].price.discountPercent").value(50));
        mvc.perform(as(get("/api/me/bookmarks").param("country", "US").param("page", "1").param("size", "1"), token))
            .andExpect(jsonPath("$.items[0].price.currentPrice").value(10)).andExpect(jsonPath("$.items[0].price.currency").value("USD"));
        verifyNoInteractions(gateway);
    }

    @Test void 상세와카탈로그는개인즐겨찾기와가격을반환하고비회원과다른회원에게상태를누출하지않는다() throws Exception {
        cachedPrice(game, "KR", "KRW", 12000, 24000);
        mvc.perform(as(put(bookmark(game)), token)).andExpect(status().isOk());
        for (String path : List.of("/api/games/" + game.getId(), "/api/games/catalog?q=관심")) {
            String prefix = path.contains("catalog") ? "$.items[0]" : "$";
            mvc.perform(as(get(path), token)).andExpect(status().isOk()).andExpect(jsonPath(prefix + ".bookmarked").value(true))
                .andExpect(jsonPath(prefix + ".price.currentPrice").value(12000));
            mvc.perform(as(get(path), otherToken)).andExpect(status().isOk()).andExpect(jsonPath(prefix + ".bookmarked").value(false));
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath(prefix + ".bookmarked").value(false));
        }
        mvc.perform(get("/api/games/catalog").param("genre", "액션").param("onlyDiscounted", "true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(game.getId()));
        verifyNoInteractions(gateway);
    }

    @Test void 관심게임뉴스필터는공개기사와기존검색조건의교집합만조회하고해제즉시반영한다() throws Exception {
        Long wanted = news("wanted", "업데이트 관심 뉴스", game, false);
        news("different-title", "다른 제목", game, false);
        news("hidden", "업데이트 숨김", game, true);
        news("other-game", "업데이트 다른 게임", other, false);
        news("unclassified", "업데이트 미분류", null, false);
        mvc.perform(as(put(bookmark(game)), token)).andExpect(status().isOk());
        mvc.perform(as(put(bookmark(other)), otherToken)).andExpect(status().isOk());
        mvc.perform(as(get("/api/articles").param("onlyBookmarkedGames", "true"), token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(as(get("/api/articles").param("onlyBookmarkedGames", "true").param("q", "업데이트")
            .param("gameId", game.getId().toString()).param("steamAppId", "570"), token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(wanted));
        mvc.perform(as(get("/api/articles").param("onlyBookmarkedGames", "true").param("gameId", other.getId().toString()), token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(as(delete(bookmark(game)), token)).andExpect(status().isOk());
        mvc.perform(as(get("/api/articles").param("onlyBookmarkedGames", "true"), token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/articles")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(4));
    }

    @Test void 카탈로그는공개뉴스수와게임번호로안정정렬하고이름과출시일정렬도지원한다() throws Exception {
        var newest = new Game("AAA 최근 게임", 100L);
        newest.syncSteamMetadata("최근 소개", LocalDate.of(2024, 2, 3), "[]", "[]", null, null, null, "[]", "[]", NEWS_TIME);
        newest = games.saveAndFlush(newest);
        news("first-public", "첫 게임 공개 뉴스", game, false);
        news("first-hidden", "첫 게임 숨김 뉴스", game, true);
        news("second-public", "둘째 게임 공개 뉴스", other, false);

        mvc.perform(get("/api/games/catalog")).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(game.getId())).andExpect(jsonPath("$.items[0].publishedArticleCount").value(1))
            .andExpect(jsonPath("$.items[1].id").value(other.getId())).andExpect(jsonPath("$.items[2].id").value(newest.getId()));
        mvc.perform(get("/api/games/catalog").param("size", "1").param("page", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(other.getId())).andExpect(jsonPath("$.totalPages").value(3));
        news("second-another", "둘째 게임의 다른 뉴스", other, false);
        mvc.perform(get("/api/games/catalog").param("sort", "news_desc"))
            .andExpect(jsonPath("$.items[0].id").value(other.getId())).andExpect(jsonPath("$.items[0].publishedArticleCount").value(2));
        mvc.perform(get("/api/games/catalog").param("sort", "name_asc"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(newest.getId()));
        mvc.perform(get("/api/games/catalog").param("sort", "release_desc"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(newest.getId()))
            .andExpect(jsonPath("$.items[1].id").value(game.getId())).andExpect(jsonPath("$.items[2].id").value(other.getId()));
    }

    @Test void 카탈로그검색은특수문자를와일드카드로취급하지않고대소문자와공백을정규화한다() throws Exception {
        games.saveAndFlush(new Game("일반 게임", 100L));
        for (String marker : List.of("%", "_", "!")) {
            Game special = games.saveAndFlush(new Game("기호 " + marker + " 게임", 200L + marker.charAt(0)));
            mvc.perform(get("/api/games/catalog").param("q", marker)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(special.getId()));
        }
        Game named = games.saveAndFlush(new Game("CASE 게임", 500L));
        mvc.perform(get("/api/games/catalog").param("q", "  case  ")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(named.getId()));
    }

    @Test void 카탈로그는국가별캐시를분리하고만료와비활성가격을할인게임으로보이지않는다() throws Exception {
        cachedPrice(game, "KR", "KRW", 12000, 24000);
        cachedPrice(game, "US", "USD", 10, 20);
        mvc.perform(get("/api/games/catalog").param("country", "US").param("sort", "name_asc"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].price.currentPrice").value(10))
            .andExpect(jsonPath("$.items[0].price.currency").value("USD"))
            .andExpect(jsonPath("$.items[1].price.currentPrice").doesNotExist());
        mvc.perform(get("/api/games/catalog").param("onSale", "true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        Instant expired = Instant.now().minusSeconds(74 * 3600);
        jdbc.update("UPDATE game_price_snapshots SET fetched_at = ?, expires_at = ? WHERE game_id = ? AND country_code = 'KR'",
            Timestamp.from(expired), Timestamp.from(expired.plusSeconds(6 * 3600)), game.getId());
        mvc.perform(get("/api/games/catalog").param("onSale", "true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/games/catalog").param("q", "관심"))
            .andExpect(jsonPath("$.items[0].price.status").value("EXPIRED"))
            .andExpect(jsonPath("$.items[0].price.currentPrice").doesNotExist());
        boolean enabled = priceProperties.isEnabled();
        priceProperties.setEnabled(false);
        try {
            mvc.perform(get("/api/games/catalog").param("country", "US").param("onlyDiscounted", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
            mvc.perform(get("/api/games/catalog").param("q", "관심").param("country", "US"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].price.enabled").value(false))
                .andExpect(jsonPath("$.items[0].price.currentPrice").doesNotExist());
        } finally {
            priceProperties.setEnabled(enabled);
        }
        verifyNoInteractions(gateway);
    }

    @Test void 뉴스는좋아요만유지하고게임즐겨찾기와독립적으로변경한다() throws Exception {
        Long articleId = news("reaction", "뉴스 반응", game, false);
        String reaction = "/api/articles/" + articleId;
        mvc.perform(as(put(reaction + "/like"), token)).andExpect(status().isOk())
            .andExpect(jsonPath("$.likeCount").value(1)).andExpect(jsonPath("$.liked").value(true))
            .andExpect(jsonPath("$.bookmarked").doesNotExist());
        mvc.perform(as(put(reaction + "/like"), token)).andExpect(jsonPath("$.likeCount").value(1));
        mvc.perform(as(put(bookmark(game)), token)).andExpect(status().isOk());
        mvc.perform(get(reaction + "/reactions")).andExpect(status().isOk())
            .andExpect(jsonPath("$.likeCount").value(1)).andExpect(jsonPath("$.liked").value(false))
            .andExpect(jsonPath("$.bookmarked").doesNotExist());
        mvc.perform(as(delete(bookmark(game)), token)).andExpect(status().isOk());
        mvc.perform(as(get(reaction + "/reactions"), token)).andExpect(jsonPath("$.liked").value(true));
        mvc.perform(as(put(reaction + "/bookmark"), token)).andExpect(status().isNotFound());
        mvc.perform(as(delete(reaction + "/bookmark"), token)).andExpect(status().isNotFound());
        mvc.perform(as(delete(reaction + "/like"), token)).andExpect(status().isOk()).andExpect(jsonPath("$.likeCount").value(0));
        mvc.perform(as(delete(reaction + "/like"), token)).andExpect(status().isOk()).andExpect(jsonPath("$.liked").value(false));
    }

    private Long news(String externalId, String title, Game target, boolean hidden) {
        Long id = store.store(new ArticleStore.Draft(source.getId(), target == null ? null : target.getId(), externalId,
            title, "기사 본문", "https://example.com/" + externalId, NEWS_TIME, "기사 본문", null, null, Article.BodyFormat.PLAIN)).id();
        if (hidden) {
            var article = articles.findById(id).orElseThrow();
            article.setStatus(Article.Status.HIDDEN);
            articles.saveAndFlush(article);
        }
        return id;
    }

    private void cachedPrice(Game target, String country, String currency, int price, int regular) {
        Instant now = Instant.now();
        jdbc.update("""
            INSERT INTO game_price_snapshots (game_id, country_code, status, current_price_amount, regular_price_amount,
                currency, discount_percent, shop_name, fetched_at, expires_at)
            VALUES (?, ?, 'AVAILABLE', ?, ?, ?, 50, '테스트 상점', ?, ?)
            """, target.getId(), country, price, regular, currency, Timestamp.from(now), Timestamp.from(now.plusSeconds(3600)));
        jdbc.update("""
            INSERT INTO game_store_prices (snapshot_id, shop_id, shop_name, current_price_amount, regular_price_amount,
                currency, discount_percent, deal_url, sort_order)
            SELECT id, 1, '테스트 상점', ?, ?, ?, 50, 'https://store.example/deal', 0
            FROM game_price_snapshots WHERE game_id = ? AND country_code = ?
            """, price, regular, currency, target.getId(), country);
    }

    private String login(String email) throws Exception {
        var response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("email", email, "password", PASSWORD))))
            .andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("accessToken").asText();
    }

    private static String bookmark(Game game) { return "/api/games/" + game.getId() + "/bookmark"; }
    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }
}
