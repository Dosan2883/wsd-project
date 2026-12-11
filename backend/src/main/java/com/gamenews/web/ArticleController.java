package com.gamenews.web;

import com.gamenews.common.auth.CurrentUser;
import com.gamenews.articles.ArticleService;
import com.gamenews.ingestion.SteamIngestionService;
import com.gamenews.ingestion.SteamProperties;
import jakarta.validation.constraints.*;
import com.gamenews.common.api.ApiException;
import com.gamenews.common.Limits;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class ArticleController {
    private final ArticleService service;
    private final SteamIngestionService ingestion;
    private final Executor executor;
    private final SteamProperties steamProperties;

    public ArticleController(ArticleService service, SteamIngestionService ingestion,
                             @Qualifier("onDemandTaskExecutor") Executor executor, SteamProperties steamProperties) {
        this.service = service;
        this.ingestion = ingestion;
        this.executor = executor;
        this.steamProperties = steamProperties;
    }

    @GetMapping("/articles")
    ArticleService.ArticlePage list(@RequestParam(defaultValue = "0") @Min(0) @Max(1000000) int page,
                                   @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
                                   @RequestParam(required = false) @Positive Long gameId,
                                   @RequestParam(required = false) @Min(1) @Max(Limits.MAX_STEAM_APP_ID) Long steamAppId,
                                   @RequestParam(defaultValue = "") @Size(max = 100) String q,
                                   @RequestParam(defaultValue = "false") boolean onlyBookmarkedGames,
                                   @AuthenticationPrincipal Jwt jwt) {
        // 공개 목록이더라도 개인화 필터는 인증이 먼저 완료되어야 한다.
        if (onlyBookmarkedGames && jwt == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "관심 게임 뉴스를 보려면 로그인해 주세요.");
        }
        var listing = service.listRequest(page, size, gameId, steamAppId, q,
            onlyBookmarkedGames ? CurrentUser.id(jwt) : null,
            !onlyBookmarkedGames && q.isBlank() && ingestion.isArchiveEnabled());
        var result = listing.page();
        Long targetAppId = listing.steamAppId();
        if (!onlyBookmarkedGames && q.isBlank() && targetAppId != null && (steamAppId == null || steamAppId.equals(targetAppId))) {
            long requestedCount = ((long) page + 1) * size;
            scheduleCollection(targetAppId, result.totalElements(), requestedCount);
        }
        return result;
    }

    @PostMapping("/games/{id}/news/archive")
    SteamIngestionService.ArchiveResult loadOlder(@PathVariable @Positive long id,
                                                 @RequestParam(defaultValue = "20") @Min(1) @Max(50) int count) {
        return ingestion.collectOlderForGame(id, count);
    }

    private void scheduleCollection(long steamAppId, long publishedCount, long requestedCount) {
        if (!steamProperties.isEnabled()) return;
        try {
            executor.execute(() -> {
                if (publishedCount < requestedCount) ingestion.collectForApp(steamAppId);
            });
        } catch (RejectedExecutionException error) {
            // 요청 스레드에 영향을 주지 않고 현재 저장된 뉴스만 반환한다.
        }
    }

    @GetMapping("/articles/{id}")
    ArticleService.Detail detail(@PathVariable @Positive Long id) { return service.detail(id); }

    @GetMapping("/games")
    List<ArticleService.GameView> games() { return service.games(); }
}
