package com.gamenews.reports;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.articles.GameRepository;
import com.gamenews.auth.ApiException;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import com.gamenews.comments.Comment;
import com.gamenews.comments.CommentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportService {
    public enum InboxSort { LATEST, MOST_REPORTED }

    public record ArticleState(long id, String title, String excerpt, Long gameId, String gameName,
                               Article.Status status, long version) {
        static ArticleState from(Article article) {
            var game = article.getGame();
            return new ArticleState(article.getId(), article.getTitle(), article.getExcerpt(),
                game == null ? null : game.getId(), game == null ? null : game.getName(), article.getStatus(), article.getVersion());
        }
    }

    public record CommentState(long id, long articleId, long userId, String body, Comment.Status status, long version) {
        static CommentState from(Comment comment) {
            return new CommentState(comment.getId(), comment.getArticleId(), comment.getUserId(), comment.getBody(),
                comment.getStatus(), comment.getVersion());
        }
    }

    public record UserState(long id, UserAccount.Status status, long version, String suspensionReason, Instant suspendedAt) {
        static UserState from(UserAccount user) {
            return new UserState(user.getId(), user.getStatus(), user.getVersion(), user.getSuspensionReason(), user.getSuspendedAt());
        }
    }

    public record UserSnapshot(UserState user, CommentState evidence) {}

    public record ReportView(long id, long reporterId, Report.TargetType targetType, long targetId,
                             Long commentId, Long reportedUserId, Long evidenceCommentId,
                             Report.Reason reasonCode, String description, JsonNode targetSnapshot, Report.Status status,
                             long version, Long resolvedBy, Instant resolvedAt, String resolutionNote, Instant createdAt) {}
    public record InboxItem(ReportView report, long reportCount) {}
    public record Detail(ReportView report, JsonNode current, long reportCount) {}
    public record AuditState(ArticleState article, Report.Status reportStatus, long reportVersion, CommentState comment, UserState user) {}
    public record ActionView(long id, Long reportId, Long previousActionId, long actorId, Report.TargetType targetType, long targetId,
                             ModerationAction.Kind action, String reason, AuditState beforeState, AuditState afterState,
                             Instant createdAt) {}
    public record Results<T>(List<T> items, int page, int size, long totalElements, int totalPages) {
        static <T> Results<T> from(Page<T> result) {
            return new Results<>(result.getContent(), result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
        }
    }

    private static final Sort RECENT = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
    private final ReportRepository reports;
    private final ModerationActionRepository actions;
    private final ArticleRepository articles;
    private final GameRepository games;
    private final CommentRepository comments;
    private final UserRepository users;
    private final EntityManager entities;
    private final ObjectMapper json;
    private final ModerationUsers moderationUsers;

    public ReportService(ReportRepository reports, ModerationActionRepository actions, ArticleRepository articles,
                         GameRepository games, CommentRepository comments, UserRepository users, EntityManager entities,
                         ObjectMapper json, ModerationUsers moderationUsers) {
        this.reports = reports;
        this.actions = actions;
        this.articles = articles;
        this.games = games;
        this.comments = comments;
        this.users = users;
        this.entities = entities;
        this.json = json;
        this.moderationUsers = moderationUsers;
    }

    @Transactional
    public ReportView submit(long reporterId, Report.TargetType type, long id, Long evidenceId, Report.Reason reason, String description) {
        var target = submissionTarget(type, id, evidenceId);
        if (reports.existsByReporterIdAndTargetTypeAndTargetId(reporterId, type, id)) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REPORT", type == Report.TargetType.ARTICLE
                ? "이미 이 뉴스를 신고했습니다." : "이미 이 대상을 신고했습니다.");
        }
        String note = description == null || description.isBlank() ? null : description.strip();
        return view(reports.saveAndFlush(new Report(reporterId, target.reference(), reason, note, encode(target.snapshot()))));
    }

    private record SubmissionTarget(Report.Reference reference, Object snapshot) {}

    private SubmissionTarget submissionTarget(Report.TargetType type, long id, Long evidenceId) {
        if (type == Report.TargetType.ARTICLE) {
            var article = lockedPublishedArticle(id);
            return new SubmissionTarget(new Report.Reference(type, id, id, null, null, null), ArticleState.from(article));
        }
        long commentId = type == Report.TargetType.COMMENT ? id : evidenceId;
        long articleId = comments.findArticleId(commentId).orElseThrow(ReportService::commentNotFound);
        lockedPublishedArticle(articleId);
        var comment = comments.findForModeration(commentId).orElseThrow(ReportService::commentNotFound);
        if (comment.getStatus() != Comment.Status.ACTIVE) throw commentNotFound();
        if (type == Report.TargetType.COMMENT) {
            return new SubmissionTarget(new Report.Reference(type, id, articleId, commentId, null, null), CommentState.from(comment));
        }
        if (comment.getUserId() != id) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EVIDENCE", "근거 댓글의 작성자와 신고 대상 사용자가 일치해야 합니다.");
        }
        var user = users.findForModeration(id).orElseThrow(ReportService::userNotFound);
        if (user.getStatus() == UserAccount.Status.SUSPENDED) throw conflict("이미 정지된 계정입니다.");
        return new SubmissionTarget(new Report.Reference(type, id, articleId, null, id, commentId),
            new UserSnapshot(UserState.from(user), CommentState.from(comment)));
    }

    @Transactional(readOnly = true)
    public Results<ReportView> mine(long reporterId, int page, int size) {
        return Results.from(reports.findByReporterId(reporterId, PageRequest.of(page, size, RECENT)).map(this::view));
    }

    @Transactional(readOnly = true)
    public Results<InboxItem> inbox(Report.Status status, InboxSort sort, int page, int size) {
        List<Report.Status> statuses = status == null ? List.of(Report.Status.values()) : List.of(status);
        return Results.from(reports.inbox(statuses, sort == InboxSort.MOST_REPORTED, PageRequest.of(page, size))
            .map(row -> new InboxItem(view(row.getReport()), row.getReportCount())));
    }

    @Transactional(readOnly = true)
    public Detail detail(long id) {
        var report = reports.findById(id).orElseThrow(ReportService::reportNotFound);
        Object current = switch (report.targetType) {
            case ARTICLE -> ArticleState.from(articles.findById(report.articleId).orElseThrow(ReportService::articleNotFound));
            case COMMENT -> CommentState.from(comments.findById(report.commentId).orElseThrow(ReportService::commentNotFound));
            case USER -> UserState.from(users.findById(report.reportedUserId).orElseThrow(ReportService::userNotFound));
        };
        return detail(report, current);
    }

    @Transactional(readOnly = true)
    public Results<ActionView> history(int page, int size) {
        return Results.from(actions.findAll(PageRequest.of(page, size, RECENT)).map(action -> new ActionView(
            action.id, action.reportId, action.previousActionId, action.actorId, action.targetType, action.targetId, action.action, action.reason,
            decode(action.beforeState, AuditState.class), decode(action.afterState, AuditState.class), action.createdAt)));
    }

    @Transactional
    public Detail apply(long id, long actorId, ModerationAction.Kind action, Long gameId, String reason,
                        long reportVersion, long targetVersion) {
        var report = reports.findById(id).orElseThrow(ReportService::reportNotFound);
        validateAction(report.targetType, action);
        // 대상 잠금 뒤 신고를 다시 읽어 대기 중 먼저 완료된 트랜잭션의 변경을 확인한다.
        Object target = lockTarget(report, actorId);
        entities.refresh(report);
        if (report.status != Report.Status.OPEN) {
            throw new ApiException(HttpStatus.CONFLICT, "REPORT_CLOSED", "이미 처리된 신고입니다.");
        }
        if (report.version != reportVersion || versionOf(target) != targetVersion) {
            throw conflict("신고 또는 대상 상태가 변경되었습니다. 새로고침 후 확인해 주세요.");
        }

        var before = auditState(report, target);
        var now = Instant.now();
        var note = reason.strip();
        if (action == ModerationAction.Kind.DISMISS) {
            // 대상 상태는 유지하며 같은 대상을 보고 있던 이전 관리자 화면을 무효화한다.
            entities.lock(target, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
            report.close(Report.Status.DISMISSED, actorId, now, note);
        } else {
            changeTarget(target, action, gameId, actorId, note);
            for (var related : reports.findByTargetTypeAndTargetIdAndStatus(report.targetType, report.targetId, Report.Status.OPEN)) {
                related.close(Report.Status.RESOLVED, actorId, now,
                    related.id.equals(report.id) ? note : "동일 대상 선행 조치로 일괄 종결");
            }
        }
        entities.flush();
        actions.saveAndFlush(new ModerationAction(report, actorId, action, note,
            encode(before), encode(auditState(report, target)), now));
        return detail(report, stateOf(target));
    }

    private Object lockTarget(Report report, long actorId) {
        return switch (report.targetType) {
            case ARTICLE -> lockedArticle(report.articleId);
            case COMMENT -> {
                lockedArticle(report.articleId);
                yield comments.findForModeration(report.commentId).orElseThrow(ReportService::commentNotFound);
            }
            case USER -> moderationUsers.lockTarget(report.reportedUserId, actorId);
        };
    }

    private static void validateAction(Report.TargetType type, ModerationAction.Kind action) {
        boolean valid = switch (action) {
            case HIDE_ARTICLE, RECLASSIFY_ARTICLE -> type == Report.TargetType.ARTICLE;
            case HIDE_COMMENT -> type == Report.TargetType.COMMENT;
            case SUSPEND_USER -> type == Report.TargetType.USER;
            case DISMISS -> true;
            case RESTORE_ARTICLE, RESTORE_COMMENT, RESTORE_USER -> false;
        };
        if (!valid) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACTION", "신고 대상에 맞는 처리 방식을 선택해 주세요.");
    }

    private void changeTarget(Object target, ModerationAction.Kind action, Long gameId, long actorId, String reason) {
        switch (target) {
            case Article article -> changeArticle(article, action, gameId);
            case Comment comment -> {
                if (comment.getStatus() != Comment.Status.ACTIVE) throw conflict("공개 중인 댓글만 숨길 수 있습니다.");
                comment.hide();
            }
            case UserAccount user -> moderationUsers.suspend(user, actorId, reason);
            default -> throw new IllegalStateException("지원하지 않는 신고 대상입니다.");
        }
    }

    private void changeArticle(Article article, ModerationAction.Kind action, Long gameId) {
        if (article.getStatus() != Article.Status.PUBLISHED) throw conflict("현재 공개된 뉴스만 숨기거나 분류를 정정할 수 있습니다.");
        if (action == ModerationAction.Kind.HIDE_ARTICLE) {
            article.setStatus(Article.Status.HIDDEN);
            return;
        }
        var game = games.findById(gameId).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "선택한 게임을 찾을 수 없습니다."));
        if (article.getGame() != null && article.getGame().getId().equals(game.getId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "GAME_UNCHANGED", "현재 분류와 다른 게임을 선택해 주세요.");
        }
        article.setGame(game);
    }

    private Article lockedArticle(long id) { return articles.findForModeration(id).orElseThrow(ReportService::articleNotFound); }

    private Article lockedPublishedArticle(long id) {
        var article = lockedArticle(id);
        if (article.getStatus() != Article.Status.PUBLISHED) throw articleNotFound();
        return article;
    }

    private Detail detail(Report report, Object current) {
        return new Detail(view(report), json.valueToTree(current), reports.countByTargetTypeAndTargetId(report.targetType, report.targetId));
    }

    private static AuditState auditState(Report report, Object target) {
        var state = stateOf(target);
        return new AuditState(state instanceof ArticleState article ? article : null, report.status, report.version,
            state instanceof CommentState comment ? comment : null, state instanceof UserState user ? user : null);
    }

    private static Object stateOf(Object target) {
        return switch (target) {
            case Article article -> ArticleState.from(article);
            case Comment comment -> CommentState.from(comment);
            case UserAccount user -> UserState.from(user);
            default -> throw new IllegalStateException("지원하지 않는 신고 대상입니다.");
        };
    }

    private static long versionOf(Object target) {
        return switch (target) {
            case Article article -> article.getVersion();
            case Comment comment -> comment.getVersion();
            case UserAccount user -> user.getVersion();
            default -> throw new IllegalStateException("지원하지 않는 신고 대상입니다.");
        };
    }

    private ReportView view(Report report) {
        return new ReportView(report.id, report.reporterId, report.targetType, report.targetId,
            report.commentId, report.reportedUserId, report.evidenceCommentId,
            report.reasonCode, report.description, decode(report.targetSnapshot, JsonNode.class), report.status, report.version,
            report.resolvedBy, report.resolvedAt, report.resolutionNote, report.createdAt);
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("신고 근거를 저장할 수 없습니다.", error); }
    }

    private <T> T decode(String value, Class<T> type) {
        try { return json.readValue(value, type); }
        catch (JsonProcessingException error) { throw new IllegalStateException("신고 근거를 읽을 수 없습니다.", error); }
    }

    private static ApiException reportNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "신고를 찾을 수 없습니다.");
    }

    private static ApiException articleNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ARTICLE_NOT_FOUND", "글을 찾을 수 없거나 공개되지 않은 글입니다.");
    }

    private static ApiException commentNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "댓글을 찾을 수 없거나 공개되지 않은 댓글입니다.");
    }

    private static ApiException userNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "신고 대상 사용자를 찾을 수 없습니다.");
    }

    private static ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT, "STATE_CONFLICT", message); }
}
