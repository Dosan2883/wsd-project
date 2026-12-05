package com.gamenews.reports;

import com.gamenews.auth.UserAccount;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class ModerationController {
    public record Suspension(@NotBlank @Size(max = 500) String reason, @NotNull @PositiveOrZero Long version) {}
    public record Recovery(@NotBlank @Size(max = 1000) String reason, @NotNull @PositiveOrZero Long version,
                           @Positive Long previousActionId) {}
    private final ModerationService service;
    public ModerationController(ModerationService service) { this.service = service; }

    @GetMapping("/users")
    ReportService.Results<ModerationService.Member> users(@RequestParam(defaultValue = "") @Size(max = 100) String q,
        @RequestParam(required = false) UserAccount.Status status,
        @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return service.members(q, status, page, size);
    }

    @PostMapping("/users/{id}/suspend")
    ModerationService.Result suspend(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt,
                                     @Valid @RequestBody Suspension request) {
        return service.suspend(id, actor(jwt), request.version(), request.reason());
    }

    @PostMapping("/users/{id}/restore")
    ModerationService.Result restoreUser(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt,
                                         @Valid @RequestBody Recovery request) {
        return service.restoreUser(id, actor(jwt), request.version(), request.reason(), request.previousActionId());
    }

    @PostMapping("/articles/{id}/restore")
    ModerationService.Result restoreArticle(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt,
                                            @Valid @RequestBody Recovery request) {
        return service.restoreArticle(id, actor(jwt), request.version(), request.reason(), request.previousActionId());
    }

    @PostMapping("/comments/{id}/restore")
    ModerationService.Result restoreComment(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt,
                                            @Valid @RequestBody Recovery request) {
        return service.restoreComment(id, actor(jwt), request.version(), request.reason(), request.previousActionId());
    }

    private static long actor(Jwt jwt) { return Long.parseLong(jwt.getSubject()); }
}
