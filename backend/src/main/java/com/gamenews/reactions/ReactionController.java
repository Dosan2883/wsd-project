package com.gamenews.reactions;

import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ReactionController {
    private final ReactionService service;
    public ReactionController(ReactionService service) { this.service = service; }

    @GetMapping("/articles/{id}/reactions")
    ReactionService.State state(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt) {
        return service.get(id, jwt == null ? null : userId(jwt));
    }

    @PutMapping("/articles/{id}/like")
    ReactionService.State like(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt) {
        return service.change(id, userId(jwt), true);
    }

    @DeleteMapping("/articles/{id}/like")
    ReactionService.State unlike(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt) {
        return service.change(id, userId(jwt), false);
    }

    private static long userId(Jwt jwt) { return Long.parseLong(jwt.getSubject()); }
}
