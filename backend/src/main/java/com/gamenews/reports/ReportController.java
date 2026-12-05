package com.gamenews.reports;

import com.gamenews.auth.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ReportController {
    public record Submission(@NotNull Report.TargetType targetType, @NotNull @Positive Long targetId,
                             @NotNull Report.Reason reasonCode, @Size(max = 1000) String description,
                             @Positive Long evidenceCommentId) {}
    public record Resolution(@NotNull ModerationAction.Kind action, @Positive Long gameId,
                             @NotBlank @Size(max = 1000) String reason, @NotNull @PositiveOrZero Long reportVersion,
                             @PositiveOrZero Long articleVersion, @PositiveOrZero Long targetVersion) {}
    public record Dismissal(@NotBlank @Size(max = 1000) String reason, @NotNull @PositiveOrZero Long reportVersion,
                            @PositiveOrZero Long articleVersion, @PositiveOrZero Long targetVersion) {}

    private final ReportService service;
    public ReportController(ReportService service) { this.service = service; }

    @PostMapping("/reports")
    @ResponseStatus(HttpStatus.CREATED)
    ReportService.ReportView submit(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Submission request) {
        if ((request.targetType() == Report.TargetType.USER) != (request.evidenceCommentId() != null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_EVIDENCE", "사용자 신고에는 근거 댓글을 지정해 주세요.");
        }
        return service.submit(userId(jwt), request.targetType(), request.targetId(), request.evidenceCommentId(),
            request.reasonCode(), request.description());
    }

    @GetMapping("/me/reports")
    ReportService.Results<ReportService.ReportView> mine(@AuthenticationPrincipal Jwt jwt,
        @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return service.mine(userId(jwt), page, size);
    }

    @GetMapping("/admin/reports")
    ReportService.Results<ReportService.InboxItem> inbox(@RequestParam(required = false) Report.Status status,
        @RequestParam(defaultValue = "LATEST") ReportService.InboxSort sort,
        @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return service.inbox(status, sort, page, size);
    }

    @GetMapping("/admin/reports/{id}")
    ReportService.Detail detail(@PathVariable @Positive long id) { return service.detail(id); }

    @PostMapping("/admin/reports/{id}/resolve")
    ReportService.Detail resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                                 @Valid @RequestBody Resolution request) {
        if (request.action() == ModerationAction.Kind.DISMISS
            || (request.action() == ModerationAction.Kind.RECLASSIFY_ARTICLE) != (request.gameId() != null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACTION", "처리 방식과 정정할 게임을 확인해 주세요.");
        }
        return service.apply(id, userId(jwt), request.action(), request.gameId(), request.reason(),
            request.reportVersion(), version(request.targetVersion(), request.articleVersion()));
    }

    @PostMapping("/admin/reports/{id}/dismiss")
    ReportService.Detail dismiss(@AuthenticationPrincipal Jwt jwt, @PathVariable @Positive long id,
                                 @Valid @RequestBody Dismissal request) {
        return service.apply(id, userId(jwt), ModerationAction.Kind.DISMISS, null, request.reason(),
            request.reportVersion(), version(request.targetVersion(), request.articleVersion()));
    }

    @GetMapping("/admin/moderation-actions")
    ReportService.Results<ReportService.ActionView> history(
        @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return service.history(page, size);
    }

    private static long userId(Jwt jwt) { return Long.parseLong(jwt.getSubject()); }

    private static long version(Long target, Long article) {
        if ((target == null) == (article == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_VERSION", "신고 대상 버전을 하나 지정해 주세요.");
        }
        return target == null ? article : target;
    }
}
