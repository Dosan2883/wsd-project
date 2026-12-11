package com.gamenews.games;

import com.gamenews.common.auth.CurrentUser;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/games")
public class GameDetailController {
    private final GameDetailService service;
    public GameDetailController(GameDetailService service) { this.service = service; }
    @GetMapping("/{id}")
    GameDetailService.Detail detail(@PathVariable @Positive long id, @RequestParam(required = false) String country,
                                    @AuthenticationPrincipal Jwt jwt) {
        return service.detail(id, country, CurrentUser.optionalId(jwt));
    }
}
