package com.gamenews.reports;

import com.gamenews.games.GameRepository;

import com.gamenews.games.Game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import java.time.Instant;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:report-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class ReportIntegrationTest {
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
    @Autowired ReportService service;
    @Autowired JdbcTemplate jdbc;

    private String passwordHash;
    private String member, other, admin;
    private long adminId, articleId;
    private Source source;
    private Game game, correctGame;

    @BeforeEach void prepare() throws Exception {
        actions.deleteAllInBatch(); reports.deleteAllInBatch(); jdbc.update("DELETE FROM comments"); articles.deleteAllInBatch();
        games.deleteAllInBatch(); sources.deleteAllInBatch(); users.deleteAllInBatch();
        if (passwordHash == null) passwordHash = passwords.encode("test-password-123");
        member = login("reader@example.com", UserAccount.Role.USER);
        other = login("other@example.com", UserAccount.Role.USER);
        admin = login("admin@example.com", UserAccount.Role.ADMIN);
        adminId = users.findByEmail("admin@example.com").orElseThrow().getId();
        source = sources.saveAndFlush(new Source("report-test", "테스트 출처"));
        game = games.saveAndFlush(new Game("기존 게임", 570L));
        correctGame = games.saveAndFlush(new Game("올바른 게임", 730L));
        articleId = createArticle("1", "공개 뉴스");
    }

    private String login(String email, UserAccount.Role role) throws Exception {
        users.saveAndFlush(new UserAccount(email, passwordHash, role));
        return body(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("email", email, "password", "test-password-123"))))
            .andExpect(status().isOk()).andReturn()).path("accessToken").asText();
    }

    private long createArticle(String key, String title) {
        return store.store(new ArticleStore.Draft(source.getId(), game.getId(), key, title, "신고 당시 발췌문",
            "https://example.com/news/" + key, Instant.now(), "신고 당시 발췌문", null, null, Article.BodyFormat.PLAIN)).id();
    }

    private JsonNode body(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsByteArray()); }

    private MockHttpServletRequestBuilder submit(String token, long target) throws Exception {
        var request = post("/api/reports").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
            "targetType", "ARTICLE", "targetId", target, "reasonCode", "WRONG_GAME", "description", "게임 태그 확인 요청")));
        return token == null ? request : request.header("Authorization", "Bearer " + token);
    }

    private long file(String token, long target) throws Exception {
        return body(mvc.perform(submit(token, target)).andExpect(status().isCreated()).andReturn()).path("id").asLong();
    }

    private MockHttpServletRequestBuilder resolve(String token, long reportId, ModerationAction.Kind action, Long targetGame) throws Exception {
        var input = new java.util.HashMap<String, Object>(Map.of("action", action, "reason", "관리자 확인 결과", "reportVersion", 0, "articleVersion", 0));
        if (targetGame != null) input.put("gameId", targetGame);
        return post("/api/admin/reports/" + reportId + "/resolve").header("Authorization", "Bearer " + token)
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input));
    }

    @Test void 접수시공개를유지하고스냅샷과본인의신고만반환한다() throws Exception {
        long id = file(member, articleId);
        mvc.perform(submit(member, articleId)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_REPORT"));
        mvc.perform(get("/api/articles/" + articleId)).andExpect(status().isOk());
        mvc.perform(get("/api/me/reports").header("Authorization", "Bearer " + member)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].id").value(id)).andExpect(jsonPath("$.items[0].status").value("OPEN"))
            .andExpect(jsonPath("$.items[0].targetSnapshot.title").value("공개 뉴스"))
            .andExpect(jsonPath("$.items[0].targetSnapshot.excerpt").value("신고 당시 발췌문"));
        mvc.perform(get("/api/me/reports").header("Authorization", "Bearer " + other))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        assertThat(actions.count()).isZero();
    }

    @Test void 비회원과일반회원및정지된관리자는권한없는작업을실행할수없다() throws Exception {
        mvc.perform(submit(null, articleId)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me/reports")).andExpect(status().isUnauthorized());
        long id = file(member, articleId);
        for (String path : List.of("/api/admin/reports", "/api/admin/reports/" + id, "/api/admin/moderation-actions")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", "Bearer " + member)).andExpect(status().isForbidden());
        }
        mvc.perform(resolve(member, id, ModerationAction.Kind.HIDE_ARTICLE, null)).andExpect(status().isForbidden());
        var account = users.findById(adminId).orElseThrow(); account.suspend("신고 검토"); users.saveAndFlush(account);
        mvc.perform(resolve(admin, id, ModerationAction.Kind.HIDE_ARTICLE, null))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
    }

    @Test void 다수신고순정렬과숨김조치의연쇄종결과이력을검증한다() throws Exception {
        long first = file(member, articleId), second = file(other, articleId);
        long otherId = createArticle("2", "다른 뉴스");
        file(other, otherId);
        mvc.perform(get("/api/admin/reports?status=OPEN&sort=MOST_REPORTED&size=1").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].report.targetId").value(articleId))
            .andExpect(jsonPath("$.items[0].reportCount").value(2)).andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(resolve(admin, first, ModerationAction.Kind.HIDE_ARTICLE, null)).andExpect(status().isOk())
            .andExpect(jsonPath("$.report.targetSnapshot.status").value("PUBLISHED"))
            .andExpect(jsonPath("$.current.status").value("HIDDEN"));
        mvc.perform(get("/api/admin/reports/" + second).header("Authorization", "Bearer " + admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.report.status").value("RESOLVED"))
            .andExpect(jsonPath("$.report.resolutionNote").value("동일 대상 선행 조치로 일괄 종결"));
        mvc.perform(get("/api/admin/moderation-actions").header("Authorization", "Bearer " + admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1))
            .andExpect(jsonPath("$.items[0].actorId").value(adminId))
            .andExpect(jsonPath("$.items[0].beforeState.article.status").value("PUBLISHED"))
            .andExpect(jsonPath("$.items[0].afterState.article.status").value("HIDDEN"));
        mvc.perform(resolve(admin, second, ModerationAction.Kind.HIDE_ARTICLE, null)).andExpect(status().isConflict());
        mvc.perform(get("/api/articles/" + articleId)).andExpect(status().isNotFound());
        mvc.perform(submit(admin, articleId)).andExpect(status().isNotFound());
        assertThat(articles.findById(otherId).orElseThrow().getStatus()).isEqualTo(Article.Status.PUBLISHED);
    }

    @Test void 게임분류정정은접수근거를보존하고같은대상신고를종결한다() throws Exception {
        long first = file(member, articleId), second = file(other, articleId);
        mvc.perform(resolve(admin, first, ModerationAction.Kind.RECLASSIFY_ARTICLE, null)).andExpect(status().isBadRequest());
        mvc.perform(resolve(admin, first, ModerationAction.Kind.RECLASSIFY_ARTICLE, correctGame.getId())).andExpect(status().isOk())
            .andExpect(jsonPath("$.report.targetSnapshot.gameName").value("기존 게임"))
            .andExpect(jsonPath("$.current.gameName").value("올바른 게임"));
        mvc.perform(get("/api/articles").param("gameId", correctGame.getId().toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(articleId));
        assertThat(reports.findById(second).orElseThrow().status).isEqualTo(Report.Status.RESOLVED);
    }

    @Test void 기각은해당신고만닫고기사공개를유지하며이전관리자화면의요청을거절한다() throws Exception {
        long first = file(member, articleId), second = file(other, articleId);
        mvc.perform(post("/api/admin/reports/" + first + "/dismiss").header("Authorization", "Bearer " + admin)
            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"공식 공지 확인\",\"reportVersion\":0,\"articleVersion\":0}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.report.status").value("DISMISSED"))
            .andExpect(jsonPath("$.current.status").value("PUBLISHED")).andExpect(jsonPath("$.current.version").value(1));
        assertThat(reports.findById(second).orElseThrow().status).isEqualTo(Report.Status.OPEN);
        mvc.perform(get("/api/articles/" + articleId)).andExpect(status().isOk());
        mvc.perform(resolve(admin, second, ModerationAction.Kind.HIDE_ARTICLE, null))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STATE_CONFLICT"));
        assertThat(actions.count()).isEqualTo(1);
    }

    @Test void 두관리자가같은대상의서로다른신고를동시에처리하면한번만커밋된다() throws Exception {
        long first = file(member, articleId), second = file(other, articleId);
        String anotherAdmin = login("second-admin@example.com", UserAccount.Role.ADMIN);
        var codes = race(() -> responseCode(resolve(admin, first, ModerationAction.Kind.HIDE_ARTICLE, null)),
            () -> responseCode(resolve(anotherAdmin, second, ModerationAction.Kind.RECLASSIFY_ARTICLE, correctGame.getId())));
        assertThat(codes).containsExactlyInAnyOrder(200, 409);
        assertThat(actions.count()).isEqualTo(1);
        assertThat(reports.findAll()).allMatch(report -> report.status == Report.Status.RESOLVED && report.version == 1);
        assertThat(articles.findById(articleId).orElseThrow().getVersion()).isEqualTo(1);
    }

    @Test void 동일사용자의동시신고도하나만저장된다() throws Exception {
        assertThat(race(() -> responseCode(submit(member, articleId)), () -> responseCode(submit(member, articleId))))
            .containsExactlyInAnyOrder(201, 409);
        assertThat(reports.count()).isEqualTo(1);
    }

    @Test void DB에서이력저장을강제로실패시키면기사와모든신고변경이롤백된다() throws Exception {
        long first = file(member, articleId), second = file(other, articleId);
        jdbc.execute("ALTER TABLE moderation_actions ADD CONSTRAINT reject_hide_for_test CHECK (action <> 'HIDE_ARTICLE')");
        try {
            assertThatThrownBy(() -> service.apply(first, adminId, ModerationAction.Kind.HIDE_ARTICLE, null, "검증", 0, 0))
                .isInstanceOf(DataIntegrityViolationException.class);
            var article = articles.findById(articleId).orElseThrow();
            assertThat(article.getStatus()).isEqualTo(Article.Status.PUBLISHED);
            assertThat(article.getVersion()).isZero();
            assertThat(reports.findAllById(List.of(first, second))).hasSize(2)
                .allMatch(report -> report.status == Report.Status.OPEN && report.resolvedAt == null && report.version == 0);
            assertThat(actions.count()).isZero();
        } finally {
            jdbc.execute("ALTER TABLE moderation_actions DROP CONSTRAINT reject_hide_for_test");
        }
    }

    private int responseCode(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, String token) {
        return request.header("Authorization", "Bearer " + token);
    }

    private MockHttpServletRequestBuilder payload(MockHttpServletRequestBuilder request, Map<String, ?> values) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(values));
    }

    private String commentPath() { return "/api/articles/" + articleId + "/comments"; }

    private long comment(String content) throws Exception {
        return body(mvc.perform(as(payload(post(commentPath()), Map.of("body", content)), member))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.mine").value(true)).andReturn()).path("id").asLong();
    }

    private MockHttpServletRequestBuilder targetReport(String token, String type, long targetId, Long evidence) throws Exception {
        var request = new java.util.HashMap<String, Object>(Map.of("targetType", type, "targetId", targetId, "reasonCode", "SPAM"));
        if (evidence != null) request.put("evidenceCommentId", evidence);
        return as(payload(post("/api/reports"), request), token);
    }

    private long fileTarget(String token, String type, long targetId, Long evidence) throws Exception {
        return body(mvc.perform(targetReport(token, type, targetId, evidence)).andExpect(status().isCreated())
            .andReturn()).path("id").asLong();
    }

    private MockHttpServletRequestBuilder moderateTarget(long reportId, String action, long version) throws Exception {
        return as(payload(post("/api/admin/reports/" + reportId + "/resolve"), Map.of("action", action,
            "reportVersion", 0, "targetVersion", version, "reason", "운영 정책 위반 확인")), admin);
    }

    @Test void 댓글은공개기사에서만작성하고본인에게만수정과삭제를허용한다() throws Exception {
        mvc.perform(payload(post(commentPath()), Map.of("body", "비회원 댓글"))).andExpect(status().isUnauthorized());
        for (String invalid : List.of(" \n\t ", "가".repeat(1001))) {
            mvc.perform(as(payload(post(commentPath()), Map.of("body", invalid)), member)).andExpect(status().isBadRequest());
        }
        long id = comment("첫 댓글");
        String path = "/api/comments/" + id;
        mvc.perform(get(commentPath())).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].body").value("첫 댓글"))
            .andExpect(jsonPath("$.items[0].mine").value(false));
        mvc.perform(as(payload(patch(path), Map.of("body", "타인의 수정")), other)).andExpect(status().isForbidden());
        mvc.perform(as(delete(path), other)).andExpect(status().isForbidden());
        mvc.perform(as(payload(patch(path), Map.of("body", "수정된 댓글", "version", 0)), member)).andExpect(status().isOk())
            .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.body").value("수정된 댓글"));
        mvc.perform(as(delete(path).param("version", "0"), member)).andExpect(status().isConflict());
        mvc.perform(as(delete(path).param("version", "1"), member)).andExpect(status().isNoContent());
        mvc.perform(get(commentPath())).andExpect(jsonPath("$.items[0].status").value("DELETED"))
            .andExpect(jsonPath("$.items[0].body").isEmpty());
        var article = articles.findById(articleId).orElseThrow(); article.setStatus(Article.Status.HIDDEN); articles.saveAndFlush(article);
        mvc.perform(get(commentPath())).andExpect(status().isNotFound());
        mvc.perform(as(payload(post(commentPath()), Map.of("body", "숨김 뉴스 댓글")), member)).andExpect(status().isNotFound());
    }

    @Test void 댓글신고는작성자의수정과삭제이후에도접수당시원문과참조를보존한다() throws Exception {
        long id = comment("신고된 원문\n두 번째 줄");
        long report = fileTarget(other, "COMMENT", id, null);
        mvc.perform(as(payload(patch("/api/comments/" + id), Map.of("body", "수정된 본문")), member)).andExpect(status().isOk());
        mvc.perform(as(delete("/api/comments/" + id), member)).andExpect(status().isNoContent());
        mvc.perform(as(get("/api/admin/reports/" + report), admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.report.commentId").value(id))
            .andExpect(jsonPath("$.report.targetSnapshot.body").value("신고된 원문\n두 번째 줄"))
            .andExpect(jsonPath("$.current.status").value("DELETED"));
        mvc.perform(moderateTarget(report, "HIDE_COMMENT", 2)).andExpect(status().isConflict());
        assertThat(reports.findById(report).orElseThrow().commentId).isEqualTo(id);
    }

    @Test void 사용자신고는실제작성자의근거를필수로검증하고근거삭제후에도정지할수있다() throws Exception {
        long author = users.findByEmail("reader@example.com").orElseThrow().getId();
        long reviewer = users.findByEmail("other@example.com").orElseThrow().getId();
        long evidence = comment("접수 시점 근거 원문");
        mvc.perform(targetReport(other, "USER", author, null)).andExpect(status().isBadRequest());
        mvc.perform(targetReport(other, "USER", reviewer, evidence)).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_EVIDENCE"));
        long report = fileTarget(other, "USER", author, evidence);
        long related = fileTarget(admin, "USER", author, evidence);
        long unrelated = fileTarget(other, "COMMENT", evidence, null);
        mvc.perform(targetReport(other, "USER", author, evidence)).andExpect(status().isConflict());
        mvc.perform(as(delete("/api/comments/" + evidence), member)).andExpect(status().isNoContent());
        mvc.perform(as(get("/api/admin/reports/" + report), admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.report.evidenceCommentId").value(evidence)).andExpect(jsonPath("$.report.reportedUserId").value(author))
            .andExpect(jsonPath("$.report.targetSnapshot.evidence.body").value("접수 시점 근거 원문"));
        mvc.perform(moderateTarget(report, "HIDE_COMMENT", 0)).andExpect(status().isBadRequest());
        mvc.perform(moderateTarget(report, "SUSPEND_USER", 0)).andExpect(status().isOk())
            .andExpect(jsonPath("$.current.status").value("SUSPENDED"));
        mvc.perform(as(payload(post(commentPath()), Map.of("body", "정지 후 요청")), member)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ACCOUNT_SUSPENDED"));
        assertThat(reports.findById(related).orElseThrow().status).isEqualTo(Report.Status.RESOLVED);
        assertThat(reports.findById(unrelated).orElseThrow().status).isEqualTo(Report.Status.OPEN);
    }

    @Test void 댓글숨김시공개응답을마스킹하고관리이력은변경전후를보존한다() throws Exception {
        long id = comment("공개 화면에서 사라질 본문");
        long report = fileTarget(other, "COMMENT", id, null);
        mvc.perform(moderateTarget(report, "HIDE_COMMENT", 0)).andExpect(status().isOk())
            .andExpect(jsonPath("$.current.status").value("HIDDEN"));
        mvc.perform(get(commentPath())).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].status").value("HIDDEN")).andExpect(jsonPath("$.items[0].body").isEmpty())
            .andExpect(jsonPath("$.items[0].authorId").isEmpty());
        mvc.perform(as(get(commentPath()), member)).andExpect(jsonPath("$.items[0].mine").value(false));
        mvc.perform(get("/api/articles/" + articleId)).andExpect(status().isOk());
        mvc.perform(as(get("/api/admin/moderation-actions"), admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].afterState.comment.status").value("HIDDEN"))
            .andExpect(jsonPath("$.items[0].beforeState.comment.body").value("공개 화면에서 사라질 본문"));
    }

    private static List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
        var ready = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(() -> { ready.await(5, TimeUnit.SECONDS); return first.call(); });
            var right = pool.submit(() -> { ready.await(5, TimeUnit.SECONDS); return second.call(); });
            return List.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS));
        }
    }
}
