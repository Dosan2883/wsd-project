package com.gamenews.reports;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import com.gamenews.comments.Comment;
import com.gamenews.comments.CommentRepository;
import com.gamenews.common.api.ApiException;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Validates a report target and stores its immutable evidence snapshot. */
@Service
class ReportSubmissionService {
    private record SubmissionTarget(Report.Reference reference, Object snapshot) {}

    private final ReportRepository reports;
    private final ArticleRepository articles;
    private final CommentRepository comments;
    private final UserRepository users;
    private final ObjectMapper json;
    private final ReportQueryService queries;

    ReportSubmissionService(ReportRepository reports, ArticleRepository articles, CommentRepository comments,
                            UserRepository users, ObjectMapper json, ReportQueryService queries) {
        this.reports = reports;
        this.articles = articles;
        this.comments = comments;
        this.users = users;
        this.json = json;
        this.queries = queries;
    }

    @Transactional
    ReportService.ReportView submit(long reporterId, Report.TargetType type, long id, Long evidenceId,
                                    Report.Reason reason, String description) {
        var target = submissionTarget(type, id, evidenceId);
        if (reports.existsByReporterIdAndTargetTypeAndTargetId(reporterId, type, id)) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REPORT", type == Report.TargetType.ARTICLE
                ? "이미 이 뉴스를 신고했습니다." : "이미 이 대상을 신고했습니다.");
        }
        String note = description == null || description.isBlank() ? null : description.strip();
        var report = reports.saveAndFlush(new Report(reporterId, target.reference(), reason, note, encode(target.snapshot())));
        return queries.view(report);
    }

    private SubmissionTarget submissionTarget(Report.TargetType type, long id, Long evidenceId) {
        if (type == Report.TargetType.ARTICLE) {
            var article = lockedPublishedArticle(id);
            return new SubmissionTarget(new Report.Reference(type, id, id, null, null, null), ReportService.ArticleState.from(article));
        }
        long commentId = type == Report.TargetType.COMMENT ? id : evidenceId;
        long articleId = comments.findArticleId(commentId).orElseThrow(ReportSubmissionService::commentNotFound);
        lockedPublishedArticle(articleId);
        var comment = comments.findForModeration(commentId).orElseThrow(ReportSubmissionService::commentNotFound);
        if (comment.getStatus() != Comment.Status.ACTIVE) throw commentNotFound();
        if (type == Report.TargetType.COMMENT) {
            return new SubmissionTarget(new Report.Reference(type, id, articleId, commentId, null, null), ReportService.CommentState.from(comment));
        }
        if (!comment.userId().equals(id)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EVIDENCE", "근거 댓글의 작성자와 신고 대상 사용자가 일치해야 합니다.");
        }
        var user = users.findForModeration(id).orElseThrow(ReportSubmissionService::userNotFound);
        if (user.getStatus() == UserAccount.Status.SUSPENDED) throw conflict("이미 정지된 계정입니다.");
        return new SubmissionTarget(new Report.Reference(type, id, articleId, null, id, commentId),
            new ReportService.UserSnapshot(ReportService.UserState.from(user), ReportService.CommentState.from(comment)));
    }

    private Article lockedPublishedArticle(long id) {
        var article = articles.findForModeration(id).orElseThrow(ReportSubmissionService::articleNotFound);
        if (article.getStatus() != Article.Status.PUBLISHED) throw articleNotFound();
        return article;
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("신고 근거를 저장할 수 없습니다.", error); }
    }

    private static ApiException conflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, "STATE_CONFLICT", message);
    }

    private static ApiException articleNotFound() {
        return ApiException.articleNotFound();
    }
    private static ApiException commentNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "글을 찾을 수 없거나 공개되지 않은 댓글입니다.");
    }
    private static ApiException userNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "신고 대상 사용자를 찾을 수 없습니다.");
    }
}
