package com.gamenews.bookmarks;

import com.gamenews.common.auth.CurrentUser;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class GameBookmarkController {
    private final GameBookmarkService service;

    public GameBookmarkController(GameBookmarkService service) { this.service = service; }

    @PutMapping("/games/{id}/bookmark")
    GameBookmarkService.State bookmark(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt) {
        return service.change(id, CurrentUser.id(jwt), true);
    }

    @DeleteMapping("/games/{id}/bookmark")
    GameBookmarkService.State removeBookmark(@PathVariable @Positive long id, @AuthenticationPrincipal Jwt jwt) {
        return service.change(id, CurrentUser.id(jwt), false);
    }

    @GetMapping("/me/bookmarks")
    GameBookmarkService.BookmarkPage bookmarks(@AuthenticationPrincipal Jwt jwt,
        @RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
        @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
        @RequestParam(required = false) String country) {
        return service.bookmarks(CurrentUser.id(jwt), page, size, country);
    }

}
