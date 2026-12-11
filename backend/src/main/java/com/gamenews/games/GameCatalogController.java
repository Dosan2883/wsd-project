package com.gamenews.games;

import com.gamenews.common.auth.CurrentUser;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/games")
public class GameCatalogController {
    private final GameCatalogService service;
    public GameCatalogController(GameCatalogService service) { this.service = service; }

    @GetMapping("/catalog")
    GameCatalogService.CatalogPage catalog(@RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
        @RequestParam(defaultValue = "24") @Min(1) @Max(50) int size,
        @RequestParam(defaultValue = "") @Size(max = 100) String q,
        @RequestParam(defaultValue = "") @Size(max = 100) String genre,
        @RequestParam(defaultValue = "false") boolean onSale,
        @RequestParam(defaultValue = "false") boolean onlyDiscounted,
        @RequestParam(defaultValue = "news_desc") String sort,
        @RequestParam(required = false) String country, @AuthenticationPrincipal Jwt jwt) {
        // 기존 API 요청을 보존하는 별칭이며 신규 클라이언트는 onSale을 사용한다.
        return service.list(page, size, q, genre, onSale || onlyDiscounted, sort, country,
            CurrentUser.optionalId(jwt));
    }
}
