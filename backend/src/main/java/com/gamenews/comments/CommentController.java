package com.gamenews.comments;

import com.gamenews.common.auth.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class CommentController {
    public record Create(@NotBlank @Size(max = 1000) String body) {}
    public record Edit(@NotBlank @Size(max = 1000) String body, @PositiveOrZero Long version) {}

    private final CommentService service;
    public CommentController(CommentService service) { this.service = service; }

    @GetMapping("/articles/{id}/comments")
    CommentService.Results list(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt,
        @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return service.list(id, CurrentUser.optionalId(jwt), page, size);
    }

    @PostMapping("/articles/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    CommentService.View create(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Create request) {
        return service.create(id, CurrentUser.id(jwt), request.body());
    }

    @PatchMapping("/comments/{id}")
    CommentService.View edit(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Edit request) {
        return service.edit(id, CurrentUser.id(jwt), request.body(), request.version());
    }

    @DeleteMapping("/comments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt,
                @RequestParam(required = false) @PositiveOrZero Long version) {
        service.delete(id, CurrentUser.id(jwt), version);
    }

}
