package com.gamenews.reports;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleRepository;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import com.gamenews.comments.Comment;
import com.gamenews.comments.CommentRepository;
import com.gamenews.common.api.ApiException;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only report inbox, detail, and moderation-history queries. */
@Service
class ReportQueryService {
    private static final Sort RECENT = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final ReportRepository reports;
    private final ModerationActionRepository actions;
    private final ArticleRepository articles;
    private final CommentRepository comments;
    private final UserRepository users;
    private final ObjectMapper json;

    ReportQueryService(ReportRepository reports, ModerationActionRepository actions, ArticleRepository articles,
                       CommentRepository comments, UserRepository users, ObjectMapper json) {
        this.reports = reports;
        this.actions = actions;
        this.articles = articles;
        this.comments = comments;
        this.users = users;
        this.json = json;
    }

    @Transactional(readOnly = true)
    ReportService.Results<ReportService.ReportView> mine(long reporterId, int page, int size) {
        return ReportService.Results.from(reports.findByReporterId(reporterId, PageRequest.of(page, size, RECENT)).map(this::view));
    }

    @Transactional(readOnly = true)
    ReportService.Results<ReportService.InboxItem> inbox(Report.Status status, ReportService.InboxSort sort, int page, int size) {
        List<Report.Status> statuses = status == null ? List.of(Report.Status.values()) : List.of(status);
        return ReportService.Results.from(reports.inbox(statuses, sort == ReportService.InboxSort.MOST_REPORTED, PageRequest.of(page, size))
            .map(row -> new ReportService.InboxItem(view(row.getReport()), row.getReportCount())));
    }

    @Transactional(readOnly = true)
    ReportService.Detail detail(long id) {
        var report = reports.findById(id).orElseThrow(ReportQueryService::reportNotFound);
        Object current = switch (report.targetType) {
            case ARTICLE -> ReportService.ArticleState.from(articles.findById(report.articleId).orElseThrow(ReportQueryService::articleNotFound));
            case COMMENT -> ReportService.CommentState.from(comments.findById(report.commentId).orElseThrow(ReportQueryService::commentNotFound));
            case USER -> ReportService.UserState.from(users.findById(report.reportedUserId).orElseThrow(ReportQueryService::userNotFound));
        };
        return detail(report, current);
    }

    @Transactional(readOnly = true)
    ReportService.Results<ReportService.ActionView> history(int page, int size) {
        return ReportService.Results.from(actions.findAll(PageRequest.of(page, size, RECENT)).map(action -> new ReportService.ActionView(
            action.id, action.reportId, action.previousActionId, action.actorId, action.targetType, action.targetId, action.action, action.reason,
            decode(action.beforeState, ReportService.AuditState.class), decode(action.afterState, ReportService.AuditState.class), action.createdAt)));
    }

    ReportService.ReportView view(Report report) {
        return new ReportService.ReportView(report.id, report.reporterId, report.targetType, report.targetId,
            report.commentId, report.reportedUserId, report.evidenceCommentId,
            report.reasonCode, report.description, decode(report.targetSnapshot, JsonNode.class), report.status, report.version,
            report.resolvedBy, report.resolvedAt, report.resolutionNote, report.createdAt);
    }

    private ReportService.Detail detail(Report report, Object current) {
        return new ReportService.Detail(view(report), json.valueToTree(current), reports.countByTargetTypeAndTargetId(report.targetType, report.targetId));
    }

    private <T> T decode(String value, Class<T> type) {
        try { return json.readValue(value, type); }
        catch (JsonProcessingException error) { throw new IllegalStateException("신고 근거를 읽을 수 없습니다.", error); }
    }

    private static ApiException reportNotFound() {
        return new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND", "신고를 찾을 수 없습니다.");
    }
    private static ApiException articleNotFound() {
        return ApiException.articleNotFound();
    }
    private static ApiException commentNotFound() {
        return new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "COMMENT_NOT_FOUND", "글을 찾을 수 없거나 공개되지 않은 댓글입니다.");
    }
    private static ApiException userNotFound() {
        return new ApiException(org.springframework.http.HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "신고 대상 사용자를 찾을 수 없습니다.");
    }
}
