package com.gamenews.reports;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.articles.ArticleStore;
import com.gamenews.articles.Game;
import com.gamenews.articles.GameRepository;
import com.gamenews.articles.Source;
import com.gamenews.articles.SourceRepository;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:moderation-recovery-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class ModerationRecoveryIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    @Autowired SourceRepository sources;
    @Autowired GameRepository games;
    @Autowired ArticleRepository articles;
    @Autowired ArticleStore store;
    @Autowired ReportRepository reports;
    @Autowired ModerationActionRepository actions;
    @Autowired JdbcTemplate jdbc;

    private String readerToken, adminToken;
    private long readerId, adminId, articleId;

    @BeforeEach void prepare() throws Exception {
        // 복구 이력이 원본 조치를 참조하므로 한 SQL 문장으로 전체 이력을 정리한다.
        jdbc.update("DELETE FROM moderation_actions");
        reports.deleteAllInBatch();
        jdbc.update("DELETE FROM comments");
        articles.deleteAllInBatch();
        games.deleteAllInBatch();
        sources.deleteAllInBatch();
        users.deleteAllInBatch();
        String hash = passwords.encode("test-password-123");
        var reader = users.saveAndFlush(new UserAccount("reader@example.com", hash, UserAccount.Role.USER));
        var admin = users.saveAndFlush(new UserAccount("admin@example.com", hash, UserAccount.Role.ADMIN));
        readerId = reader.getId();
        adminId = admin.getId();
        readerToken = login("reader@example.com");
        adminToken = login("admin@example.com");
        var source = sources.saveAndFlush(new Source("recovery-test", "복구 검증 출처"));
        var game = games.saveAndFlush(new Game("복구 검증 게임", 570L));
        articleId = store.store(new ArticleStore.Draft(source.getId(), game.getId(), "recovery-1", "복구할 뉴스", "보존할 본문",
            "https://example.com/recovery", Instant.now(), "보존할 본문", null, null, Article.BodyFormat.PLAIN)).id();
    }

    private String login(String email) throws Exception {
        return body(mvc.perform(payload(post("/api/auth/login"), Map.of("email", email, "password", "test-password-123")))
            .andExpect(status().isOk()).andReturn()).path("accessToken").asText();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private MockHttpServletRequestBuilder payload(MockHttpServletRequestBuilder request, Map<String, ?> value) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(value));
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }

    private MockHttpServletRequestBuilder operation(String path, String token, long version, Long previousActionId) throws Exception {
        var input = new HashMap<String, Object>(Map.of("reason", "검토 결과에 따른 조치", "version", version));
        if (previousActionId != null) input.put("previousActionId", previousActionId);
        return authenticated(payload(post(path), input), token);
    }

    private JsonNode history() throws Exception {
        return body(mvc.perform(authenticated(get("/api/admin/moderation-actions"), adminToken))
            .andExpect(status().isOk()).andReturn());
    }

    private long comment() throws Exception {
        return body(mvc.perform(authenticated(payload(post("/api/articles/" + articleId + "/comments"), Map.of("body", "복구할 댓글")), readerToken))
            .andExpect(status().isCreated()).andReturn()).path("id").asLong();
    }

    private long report(String type, long target) throws Exception {
        return body(mvc.perform(authenticated(payload(post("/api/reports"), Map.of(
            "targetType", type, "targetId", target, "reasonCode", "OTHER")), readerToken))
            .andExpect(status().isCreated()).andReturn()).path("id").asLong();
    }

    private long hide(String type, long target, String action) throws Exception {
        long reportId = report(type, target);
        mvc.perform(authenticated(payload(post("/api/admin/reports/" + reportId + "/resolve"), Map.of(
            "action", action, "reason", "운영 정책 검토", "reportVersion", 0, "targetVersion", 0)), adminToken))
            .andExpect(status().isOk());
        return reportId;
    }

    @Test void 회원목록과관리조치는활성관리자만사용하고입력범위를검증한다() throws Exception {
        mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(authenticated(get("/api/admin/users"), readerToken)).andExpect(status().isForbidden());
        mvc.perform(operation("/api/admin/users/" + readerId + "/suspend", readerToken, 0, null)).andExpect(status().isForbidden());
        mvc.perform(authenticated(get("/api/admin/users").param("q", "reader").param("status", "ACTIVE"), adminToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].email").value("reader@example.com"))
            .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());
        mvc.perform(authenticated(get("/api/admin/users").param("size", "51"), adminToken)).andExpect(status().isBadRequest());
        mvc.perform(authenticated(payload(post("/api/admin/users/" + readerId + "/suspend"), Map.of("reason", "  ", "version", 0)), adminToken))
            .andExpect(status().isBadRequest());
    }

    @Test void 직접정지와해제는기존JWT차단과복구를즉시반영하고원본조치참조를남긴다() throws Exception {
        var suspension = body(mvc.perform(operation("/api/admin/users/" + readerId + "/suspend", adminToken, 0, null))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED")).andReturn());
        long previousActionId = suspension.path("actionId").asLong();
        assertThat(previousActionId).isPositive();
        mvc.perform(authenticated(get("/api/me"), readerToken)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        mvc.perform(operation("/api/admin/users/" + readerId + "/suspend", adminToken, 1, null)).andExpect(status().isConflict());

        mvc.perform(operation("/api/admin/users/" + readerId + "/restore", adminToken, 1, previousActionId))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE")).andExpect(jsonPath("$.version").value(2));
        mvc.perform(authenticated(get("/api/me"), readerToken)).andExpect(status().isOk());
        mvc.perform(operation("/api/admin/users/" + readerId + "/restore", adminToken, 2, previousActionId)).andExpect(status().isConflict());
        assertThat(users.findById(readerId).orElseThrow().getSuspensionReason()).isNull();
        var newest = history().path("items").get(0);
        assertThat(newest.path("action").asText()).isEqualTo("RESTORE_USER");
        assertThat(newest.path("previousActionId").asLong()).isEqualTo(previousActionId);
        assertThat(newest.path("actorId").asLong()).isEqualTo(adminId);
        assertThat(actions.count()).isEqualTo(2);
    }

    @Test void 마지막활성관리자인본인의계정정지를거절한다() throws Exception {
        mvc.perform(operation("/api/admin/users/" + adminId + "/suspend", adminToken, 0, null)).andExpect(status().isConflict());
        assertThat(users.findById(adminId).orElseThrow().getStatus()).isEqualTo(UserAccount.Status.ACTIVE);
        assertThat(actions.count()).isZero();
    }

    @Test void 두관리자가서로를동시에정지해도활성관리자는한명이상남는다() throws Exception {
        var secondAdmin = users.saveAndFlush(new UserAccount("second-admin@example.com", passwords.encode("test-password-123"), UserAccount.Role.ADMIN));
        String secondToken = login("second-admin@example.com");
        var barrier = new CyclicBarrier(2);
        Callable<Integer> first = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return mvc.perform(operation("/api/admin/users/" + secondAdmin.getId() + "/suspend", adminToken, 0, null))
                .andReturn().getResponse().getStatus();
        };
        Callable<Integer> second = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return mvc.perform(operation("/api/admin/users/" + adminId + "/suspend", secondToken, 0, null))
                .andReturn().getResponse().getStatus();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(first);
            var right = pool.submit(second);
            var codes = List.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS));
            assertThat(codes).contains(200).allMatch(code -> code == 200 || code == 403 || code == 409);
            assertThat(codes.stream().filter(code -> code == 200).count()).isEqualTo(1);
        }
        assertThat(users.findAll().stream().filter(user -> user.getRole() == UserAccount.Role.ADMIN && user.getStatus() == UserAccount.Status.ACTIVE).count())
            .isEqualTo(1);
        assertThat(actions.count()).isEqualTo(1);
    }

    @Test void 뉴스복구는기존종결신고와근거를보존하고복구이력만추가한다() throws Exception {
        long reportId = hide("ARTICLE", articleId, "HIDE_ARTICLE");
        long originalActionId = history().path("items").get(0).path("id").asLong();
        var before = reports.findById(reportId).orElseThrow();
        String snapshot = before.targetSnapshot;
        long reportVersion = before.version;
        mvc.perform(get("/api/articles/" + articleId)).andExpect(status().isNotFound());

        mvc.perform(operation("/api/admin/articles/" + articleId + "/restore", adminToken, 1, originalActionId))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(get("/api/articles/" + articleId)).andExpect(status().isOk()).andExpect(jsonPath("$.body").value("보존할 본문"));
        var preserved = reports.findById(reportId).orElseThrow();
        assertThat(preserved.status).isEqualTo(Report.Status.RESOLVED);
        assertThat(preserved.version).isEqualTo(reportVersion);
        assertThat(preserved.targetSnapshot).isEqualTo(snapshot);
        assertThat(actions.count()).isEqualTo(2);
        assertThat(history().path("items").get(0).path("previousActionId").asLong()).isEqualTo(originalActionId);
        mvc.perform(operation("/api/admin/articles/" + articleId + "/restore", adminToken, 2, originalActionId)).andExpect(status().isConflict());
    }

    @Test void 댓글숨김은복구할수있고작성자가삭제한댓글은복구할수없다() throws Exception {
        long id = comment();
        long reportId = hide("COMMENT", id, "HIDE_COMMENT");
        long originalActionId = history().path("items").get(0).path("id").asLong();
        mvc.perform(operation("/api/admin/comments/" + id + "/restore", adminToken, 1, originalActionId))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(get("/api/articles/" + articleId + "/comments"))
            .andExpect(jsonPath("$.items[0].body").value("복구할 댓글"));
        assertThat(reports.findById(reportId).orElseThrow().status).isEqualTo(Report.Status.RESOLVED);

        mvc.perform(authenticated(delete("/api/comments/" + id).param("version", "2"), readerToken)).andExpect(status().isNoContent());
        mvc.perform(operation("/api/admin/comments/" + id + "/restore", adminToken, 3, originalActionId)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT status FROM comments WHERE id=?", String.class, id)).isEqualTo("DELETED");
        assertThat(actions.count()).isEqualTo(2);
    }

    @Test void 같은뉴스의동시복구요청은하나만반영된다() throws Exception {
        hide("ARTICLE", articleId, "HIDE_ARTICLE");
        long originalActionId = history().path("items").get(0).path("id").asLong();
        var barrier = new CyclicBarrier(2);
        Callable<Integer> restore = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return mvc.perform(operation("/api/admin/articles/" + articleId + "/restore", adminToken, 1, originalActionId))
                .andReturn().getResponse().getStatus();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(restore);
            var second = pool.submit(restore);
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(articles.findById(articleId).orElseThrow().getVersion()).isEqualTo(2);
        assertThat(actions.count()).isEqualTo(2);
    }

    @Test void 복구이력저장이실패하면대상복구도롤백된다() throws Exception {
        hide("ARTICLE", articleId, "HIDE_ARTICLE");
        long originalActionId = history().path("items").get(0).path("id").asLong();
        jdbc.execute("ALTER TABLE moderation_actions ADD CONSTRAINT reject_restore_for_test CHECK (action <> 'RESTORE_ARTICLE')");
        try {
            assertThatThrownBy(() -> mvc.perform(operation("/api/admin/articles/" + articleId + "/restore", adminToken, 1, originalActionId)))
                .hasRootCauseInstanceOf(org.h2.jdbc.JdbcSQLIntegrityConstraintViolationException.class);
            var article = articles.findById(articleId).orElseThrow();
            assertThat(article.getStatus().name()).isEqualTo("HIDDEN");
            assertThat(article.getVersion()).isEqualTo(1);
            assertThat(actions.count()).isEqualTo(1);
        } finally {
            jdbc.execute("ALTER TABLE moderation_actions DROP CONSTRAINT reject_restore_for_test");
        }
    }
}
