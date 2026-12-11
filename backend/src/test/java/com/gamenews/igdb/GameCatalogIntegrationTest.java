package com.gamenews.igdb;

import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.articles.ArticleStore;
import com.gamenews.articles.Game;
import com.gamenews.articles.GameRepository;
import com.gamenews.articles.Source;
import com.gamenews.articles.SourceRepository;
import com.gamenews.pricing.ItadGateway;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:game-catalog-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "integration.itad.enabled=true", "integration.itad.api-key=local-test-key",
    "integration.itad.scheduling-enabled=false", "integration.itad.max-stale-hours=72"
})
@AutoConfigureMockMvc
@Transactional
class GameCatalogIntegrationTest {
    private static final String CATALOG = "/api/games/catalog";

    @Autowired MockMvc mvc;
    @Autowired GameRepository games;
    @Autowired SourceRepository sources;
    @Autowired ArticleRepository articles;
    @Autowired ArticleStore articlesStore;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean ItadGateway gateway;

    @Test void 공개뉴스수로정렬한뒤페이징하고검색에서와일드카드를일반문자로취급한다() throws Exception {
        Game searched = games.saveAndFlush(new Game("Alpha 100%_!", 730L));
        Game busiest = games.saveAndFlush(new Game("제트 게임", 570L));
        Game empty = games.saveAndFlush(new Game("alpha 빈 칸", 440L));
        var source = sources.saveAndFlush(new Source("catalog-test", "카탈로그 공지"));
        article(source, busiest, "first", false);
        article(source, busiest, "second", false);
        article(source, searched, "published", false);
        article(source, searched, "hidden1", true);
        article(source, searched, "hidden2", true);

        mvc.perform(get(CATALOG).param("size", "1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(3))
            .andExpect(jsonPath("$.totalPages").value(3))
            .andExpect(jsonPath("$.items[0].id").value(busiest.getId().intValue()))
            .andExpect(jsonPath("$.items[0].publishedArticleCount").value(2));
        mvc.perform(get(CATALOG).param("size", "1").param("page", "1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(searched.getId().intValue()))
            .andExpect(jsonPath("$.items[0].publishedArticleCount").value(1));
        mvc.perform(get(CATALOG).param("sort", "name_asc")).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].name").value(searched.getName()))
            .andExpect(jsonPath("$.items[1].name").value(empty.getName()))
            .andExpect(jsonPath("$.items[1].publishedArticleCount").value(0));
        mvc.perform(get(CATALOG).param("q", "ALPHA 100%_!")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].id").value(searched.getId().intValue()))
            .andExpect(jsonPath("$.items[0].price.status").value("UNMAPPED"));
        mvc.perform(get(CATALOG).param("sort", "invalid")).andExpect(status().isBadRequest());
        verifyNoInteractions(gateway);
    }

    @Test void 할인필터와정렬은선택국가의유효한캐시만사용한다() throws Exception {
        Game expired = games.saveAndFlush(new Game("C 만료된 게임", 730L));
        Game stale = games.saveAndFlush(new Game("B 갱신 대기 게임", 570L));
        Game free = games.saveAndFlush(new Game("A 무료 행사 게임", 440L));
        Game unavailable = games.saveAndFlush(new Game("D 한국 판매처 없는 게임", 400L));
        Instant now = Instant.now();
        snapshot(expired, "KR", "AVAILABLE", 90, 100, now.minus(73, ChronoUnit.HOURS));
        snapshot(stale, "KR", "AVAILABLE", 50, 500, now.minus(7, ChronoUnit.HOURS));
        snapshot(free, "KR", "AVAILABLE", 100, 0, now);
        snapshot(unavailable, "KR", "NO_LISTING", null, null, now);
        snapshot(unavailable, "US", "AVAILABLE", 80, 200, now);

        mvc.perform(get(CATALOG).param("onSale", "true").param("sort", "name_asc").param("size", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
            .andExpect(jsonPath("$.items[0].id").value(free.getId().intValue()))
            .andExpect(jsonPath("$.items[0].price.currentPrice").value(0.0));
        mvc.perform(get(CATALOG).param("onSale", "true").param("sort", "name_asc").param("size", "1").param("page", "1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(stale.getId().intValue()))
            .andExpect(jsonPath("$.items[0].price.stale").value(true));
        mvc.perform(get(CATALOG).param("country", "US").param("onSale", "true"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].id").value(unavailable.getId().intValue()))
            .andExpect(jsonPath("$.items[0].price.country").value("US"));
        mvc.perform(get(CATALOG).param("q", unavailable.getName()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].price.status").value("NO_LISTING"))
            .andExpect(jsonPath("$.items[0].price.currentPrice").value(nullValue()));
        mvc.perform(get(CATALOG).param("q", expired.getName()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].price.status").value("EXPIRED"))
            .andExpect(jsonPath("$.items[0].price.discountPercent").value(nullValue()));
        mvc.perform(get(CATALOG).param("country", "ZZ")).andExpect(status().isBadRequest());
        verifyNoInteractions(gateway);
    }

    private void article(Source source, Game game, String key, boolean hidden) {
        var stored = articlesStore.store(new ArticleStore.Draft(source.getId(), game.getId(), key, "공지 " + key,
            "게임 뉴스", "https://example.com/" + key, Instant.now(), "게임 뉴스", null, null, Article.BodyFormat.PLAIN));
        if (hidden) {
            Article article = articles.findById(stored.id()).orElseThrow();
            article.setStatus(Article.Status.HIDDEN);
            articles.saveAndFlush(article);
        }
    }

    private void snapshot(Game game, String country, String status, Integer discount, Integer current, Instant fetchedAt) {
        jdbc.update("""
            insert into game_price_snapshots
                (game_id, country_code, status, current_price_amount, regular_price_amount, currency,
                 discount_percent, fetched_at, expires_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, game.getId(), country, status, current, current == null ? null : 1000,
            current == null ? null : country.equals("KR") ? "KRW" : "USD", discount,
            Timestamp.from(fetchedAt), Timestamp.from(fetchedAt.plus(6, ChronoUnit.HOURS)));
    }
}
