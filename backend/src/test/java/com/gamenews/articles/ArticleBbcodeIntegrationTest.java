package com.gamenews.articles;

import com.gamenews.games.GameRepository;

import com.gamenews.games.Game;

import com.gamenews.common.api.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 노션 계획에 따라 테스트 실행 및 결과 판정은 개발자가 직접 수행한다. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:article-bbcode;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class ArticleBbcodeIntegrationTest {
    private static final Instant PUBLISHED = Instant.parse("2026-12-01T00:00:00Z");
    private static final String PLAIN = "원래 평문 본문";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ArticleStore store;
    @Autowired ArticleRepository articles;
    @Autowired SourceRepository sources;
    @Autowired GameRepository games;
    private Source source;
    private Game game;

    @BeforeEach void prepare() {
        for (String table : List.of("moderation_actions", "reports", "article_likes", "game_bookmarks", "comments",
            "articles", "ingestion_runs", "game_companies", "companies", "game_price_snapshots", "games", "sources", "users")) {
            jdbc.update("DELETE FROM " + table);
        }
        source = sources.saveAndFlush(new Source("bbcode-test", "BBCode 테스트 출처"));
        game = games.saveAndFlush(new Game("원래 게임", 570L));
    }

    @Test void 이전생성자는평문을유지하고상세에만서식필드를추가한다() throws Exception {
        long id = store.store(plainDraft("plain")).id();
        mvc.perform(get("/api/articles/" + id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.body").value(PLAIN)).andExpect(jsonPath("$.bodyFormat").value("PLAIN"))
            .andExpect(jsonPath("$.bodyBbcode").doesNotExist());
        mvc.perform(get("/api/articles")).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].bodyBbcode").doesNotExist())
            .andExpect(jsonPath("$.items[0].bodyFormat").doesNotExist());
    }

    @Test void BBCode는평문발췌를바꾸지않고별도로저장하여상세에서반환한다() throws Exception {
        String bbcode = "[h2]원문 제목[/h2][b]강조[/b]";
        long id = store.store(richDraft("rich", bbcode)).id();
        mvc.perform(get("/api/articles/" + id)).andExpect(status().isOk())
            .andExpect(jsonPath("$.body").value(PLAIN)).andExpect(jsonPath("$.excerpt").value(PLAIN))
            .andExpect(jsonPath("$.bodyBbcode").value(bbcode)).andExpect(jsonPath("$.bodyFormat").value("STEAM_BBCODE"));
        var duplicate = store.store(richDraft("rich", "[i]나중에 수집한 서식[/i]"));
        assertThat(duplicate.created()).isFalse();
        assertThat(articles.findById(id).orElseThrow().getBodyBbcode()).isEqualTo(bbcode);
    }

    @Test void 숨김기사백필은관리자분류와기존내용및중복집계를보존한다() throws Exception {
        long id = store.store(plainDraft("hidden")).id();
        var corrected = games.saveAndFlush(new Game("관리자가 정정한 게임", 730L));
        var article = articles.findById(id).orElseThrow();
        article.setStatus(Article.Status.HIDDEN);
        article.setGame(corrected);
        long before = articles.saveAndFlush(article).getVersion();
        var draft = new ArticleStore.Draft(source.getId(), game.getId(), "hidden", "재수집 제목", "재수집 평문",
            "https://example.com/changed", PUBLISHED.plusSeconds(60), "재수집 발췌", null,
            "[b]채워 넣은 원문[/b]", Article.BodyFormat.STEAM_BBCODE);

        var stored = store.store(draft);

        assertThat(stored.id()).isEqualTo(id);
        assertThat(stored.created()).isFalse();
        var preserved = articles.findById(id).orElseThrow();
        assertThat(preserved.getStatus()).isEqualTo(Article.Status.HIDDEN);
        assertThat(preserved.getGame().getId()).isEqualTo(corrected.getId());
        assertThat(preserved.getTitle()).isEqualTo("기존 기사");
        assertThat(preserved.getBody()).isEqualTo(PLAIN);
        assertThat(preserved.getExcerpt()).isEqualTo(PLAIN);
        assertThat(preserved.getPublishedAt()).isEqualTo(PUBLISHED);
        assertThat(preserved.getOriginalUrl()).isEqualTo("https://example.com/original");
        assertThat(preserved.getBodyBbcode()).isEqualTo(draft.bodyBbcode());
        assertThat(preserved.getBodyFormat()).isEqualTo(Article.BodyFormat.STEAM_BBCODE);
        assertThat(preserved.getVersion()).isEqualTo(before + 1);
        assertThat(articles.count()).isEqualTo(1);
        mvc.perform(get("/api/articles/" + id)).andExpect(status().isNotFound());
    }

    @Test void 동시백필은한번만채우고기존BBCode를덮어쓰지않는다() throws Exception {
        long id = store.store(plainDraft("concurrent")).id();
        long version = articles.findById(id).orElseThrow().getVersion();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { ready.countDown(); assertThat(start.await(5, TimeUnit.SECONDS)).isTrue(); return store.store(richDraft("concurrent", "[b]첫 요청[/b]")); });
            var second = executor.submit(() -> { ready.countDown(); assertThat(start.await(5, TimeUnit.SECONDS)).isTrue(); return store.store(richDraft("concurrent", "[i]둘째 요청[/i]")); });
            try { assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); }
            finally { start.countDown(); }
            assertThat(first.get(10, TimeUnit.SECONDS).created()).isFalse();
            assertThat(second.get(10, TimeUnit.SECONDS).created()).isFalse();
        } finally { start.countDown(); }
        var article = articles.findById(id).orElseThrow();
        assertThat(article.getBodyBbcode()).isIn("[b]첫 요청[/b]", "[i]둘째 요청[/i]");
        assertThat(article.getVersion()).isEqualTo(version + 1);
        assertThat(article.getBody()).isEqualTo(PLAIN);
        assertThat(articles.count()).isEqualTo(1);
    }

    @Test void 형식과BBCode의불일치및본문상한초과는저장하지않는다() {
        for (var draft : List.of(
            richDraft("blank", " "), richDraft("large", "a".repeat(200001)),
            new ArticleStore.Draft(source.getId(), game.getId(), "missing", "기존 기사", PLAIN,
                "https://example.com/original", PUBLISHED, PLAIN, null, null, Article.BodyFormat.STEAM_BBCODE),
            new ArticleStore.Draft(source.getId(), game.getId(), "mismatch", "기존 기사", PLAIN,
                "https://example.com/original", PUBLISHED, PLAIN, null, "[b]서식[/b]", Article.BodyFormat.PLAIN))) {
            assertThatThrownBy(() -> store.store(draft)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo("INVALID_ARTICLE"));
        }
        assertThat(articles.count()).isZero();
    }

    private ArticleStore.Draft plainDraft(String externalId) {
        return new ArticleStore.Draft(source.getId(), game.getId(), externalId, "기존 기사", PLAIN,
            "https://example.com/original", PUBLISHED, PLAIN, null, null, Article.BodyFormat.PLAIN);
    }
    private ArticleStore.Draft richDraft(String externalId, String bbcode) {
        return new ArticleStore.Draft(source.getId(), game.getId(), externalId, "기존 기사", PLAIN,
            "https://example.com/original", PUBLISHED, PLAIN, null, bbcode, Article.BodyFormat.STEAM_BBCODE);
    }
}
