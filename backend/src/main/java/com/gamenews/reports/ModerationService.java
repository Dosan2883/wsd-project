package com.gamenews.reports;

import com.gamenews.common.text.SearchPatterns;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.common.api.ApiException;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import com.gamenews.comments.Comment;
import com.gamenews.comments.CommentRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModerationService {
    public record Member(long id, String email, UserAccount.Role role, UserAccount.Status status, long version,
                         String suspensionReason, Instant suspendedAt) {
        static Member from(UserAccount user) {
            return new Member(user.getId(), user.getEmail(), user.getRole(), user.getStatus(), user.getVersion(),
                user.getSuspensionReason(), user.getSuspendedAt());
        }
    }
    public record Result(Report.TargetType targetType, long targetId, String status, long version, long actionId) {}

    private final UserRepository users;
    private final ArticleRepository articles;
    private final CommentRepository comments;
    private final ModerationActionRepository actions;
    private final ReportRepository reports;
    private final ModerationUsers moderationUsers;
    private final EntityManager entities;
    private final ObjectMapper json;

    public ModerationService(UserRepository users, ArticleRepository articles, CommentRepository comments,
                             ModerationActionRepository actions, ReportRepository reports, ModerationUsers moderationUsers,
                             EntityManager entities, ObjectMapper json) {
        this.users = users;
        this.articles = articles;
        this.comments = comments;
        this.actions = actions;
        this.reports = reports;
        this.moderationUsers = moderationUsers;
        this.entities = entities;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public ReportService.Results<Member> members(String query, UserAccount.Status status, int page, int size) {
        String pattern = com.gamenews.common.text.SearchPatterns.contains(query);
        return ReportService.Results.from(users.findForAdmin(status, pattern, PageRequest.of(page, size, Sort.by("id")))
            .map(Member::from));
    }

    @Transactional
    public Result suspend(long id, long actorId, long version, String reason) {
        var user = moderationUsers.lockTarget(id, actorId);
        checkVersion(user.getVersion(), version);
        var before = userAudit(user);
        moderationUsers.suspend(user, actorId, reason.strip());
        var openReports = reports.findByTargetTypeAndTargetIdAndStatus(Report.TargetType.USER, id, Report.Status.OPEN);
        var now = Instant.now();
        for (var report : openReports) report.close(Report.Status.RESOLVED, actorId, now, "회원 관리에서 계정 정지로 일괄 종결");
        entities.flush();
        var action = save(Report.TargetType.USER, id, null, actorId, ModerationAction.Kind.SUSPEND_USER, reason,
            before, userAudit(user));
        return new Result(Report.TargetType.USER, id, user.getStatus().name(), user.getVersion(), action.id);
    }

    @Transactional
    public Result restoreUser(long id, long actorId, long version, String reason, Long previousActionId) {
        var user = moderationUsers.lockTarget(id, actorId);
        checkVersion(user.getVersion(), version);
        if (user.getStatus() != UserAccount.Status.SUSPENDED) throw conflict("이미 활성 상태인 계정입니다.");
        var previous = previous(Report.TargetType.USER, id, ModerationAction.Kind.SUSPEND_USER, previousActionId);
        var before = userAudit(user);
        user.restore();
        entities.flush();
        var action = save(Report.TargetType.USER, id, previous, actorId, ModerationAction.Kind.RESTORE_USER,
            reason, before, userAudit(user));
        return new Result(Report.TargetType.USER, id, user.getStatus().name(), user.getVersion(), action.id);
    }

    @Transactional
    public Result restoreArticle(long id, long actorId, long version, String reason, Long previousActionId) {
        var article = articles.findForModeration(id).orElseThrow(() -> missing("뉴스"));
        checkVersion(article.getVersion(), version);
        if (article.getStatus() != Article.Status.HIDDEN) throw conflict("이미 공개 상태인 뉴스입니다.");
        var previous = previous(Report.TargetType.ARTICLE, id, ModerationAction.Kind.HIDE_ARTICLE, previousActionId);
        var before = articleAudit(article);
        article.setStatus(Article.Status.PUBLISHED);
        entities.flush();
        var action = save(Report.TargetType.ARTICLE, id, previous, actorId, ModerationAction.Kind.RESTORE_ARTICLE,
            reason, before, articleAudit(article));
        return new Result(Report.TargetType.ARTICLE, id, article.getStatus().name(), article.getVersion(), action.id);
    }

    @Transactional
    public Result restoreComment(long id, long actorId, long version, String reason, Long previousActionId) {
        long articleId = comments.findArticleId(id).orElseThrow(() -> missing("댓글"));
        articles.findForModeration(articleId).orElseThrow(() -> missing("뉴스"));
        var comment = comments.findForModeration(id).orElseThrow(() -> missing("댓글"));
        checkVersion(comment.getVersion(), version);
        if (comment.getStatus() == Comment.Status.DELETED) {
            throw new ApiException(HttpStatus.CONFLICT, "COMMENT_DELETED", "작성자가 삭제한 댓글은 복구할 수 없습니다.");
        }
        if (comment.getStatus() != Comment.Status.HIDDEN) throw conflict("이미 공개 상태인 댓글입니다.");
        var previous = previous(Report.TargetType.COMMENT, id, ModerationAction.Kind.HIDE_COMMENT, previousActionId);
        var before = commentAudit(comment);
        comment.restore();
        entities.flush();
        var action = save(Report.TargetType.COMMENT, id, previous, actorId, ModerationAction.Kind.RESTORE_COMMENT,
            reason, before, commentAudit(comment));
        return new Result(Report.TargetType.COMMENT, id, comment.getStatus().name(), comment.getVersion(), action.id);
    }

    private ModerationAction previous(Report.TargetType type, long id, ModerationAction.Kind kind, Long expectedId) {
        var previous = actions.findFirstByTargetTypeAndTargetIdAndActionOrderByIdDesc(type, id, kind).orElse(null);
        if (expectedId != null && (previous == null || !previous.id.equals(expectedId))) {
            throw conflict("복구할 이전 조치가 변경되었습니다. 이력을 새로고침해 주세요.");
        }
        return previous;
    }

    private ModerationAction save(Report.TargetType type, long id, ModerationAction previous, long actorId,
                                  ModerationAction.Kind kind, String reason, ReportService.AuditState before,
                                  ReportService.AuditState after) {
        return actions.saveAndFlush(new ModerationAction(type, id, previous == null ? null : previous.reportId,
            previous == null ? null : previous.id, actorId, kind, reason.strip(), encode(before), encode(after), Instant.now()));
    }

    private static ReportService.AuditState userAudit(UserAccount user) {
        return new ReportService.AuditState(null, null, 0, null, ReportService.UserState.from(user));
    }
    private static ReportService.AuditState articleAudit(Article article) {
        return new ReportService.AuditState(ReportService.ArticleState.from(article), null, 0, null, null);
    }
    private static ReportService.AuditState commentAudit(Comment comment) {
        return new ReportService.AuditState(null, null, 0, ReportService.CommentState.from(comment), null);
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("조치 이력을 저장할 수 없습니다.", error); }
    }

    private static void checkVersion(long actual, long expected) {
        if (actual != expected) throw conflict("다른 요청이 먼저 상태를 변경했습니다. 새로고침 후 다시 확인해 주세요.");
    }
    private static ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT, "STATE_CONFLICT", message); }
    private static ApiException missing(String name) { return new ApiException(HttpStatus.NOT_FOUND, "TARGET_NOT_FOUND", name + " 대상을 찾을 수 없습니다."); }
}
