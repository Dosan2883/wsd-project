package com.gamenews.articles;

import com.gamenews.ingestion.SteamIngestionService;
import com.gamenews.ingestion.SteamProperties;
import com.gamenews.auth.ApiException;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ConcurrentHashMap;
import jakarta.validation.constraints.*;
import java.util.List;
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
    private final ArticleRepository articles;
    private final Executor executor;
    private final SteamProperties steamProperties;
    private final Set<Long> pendingCollections = ConcurrentHashMap.newKeySet();

    public ArticleController(ArticleService service, SteamIngestionService ingestion, ArticleRepository articles,
                             @Qualifier("syncTaskExecutor") Executor executor, SteamProperties steamProperties) {
        this.service = service;
        this.ingestion = ingestion;
        this.articles = articles;
        this.executor = executor;
        this.steamProperties = steamProperties;
    }

    @GetMapping("/articles")
    ArticleService.ArticlePage list(@RequestParam(defaultValue = "0") @Min(0) int page,
                                   @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
                                   @RequestParam(required = false) @Positive Long gameId,
                                   @RequestParam(required = false) @Min(1) @Max(4294967295L) Long steamAppId,
                                   @RequestParam(required = false) @Size(max = 150) String gameName,
                                   @RequestParam(defaultValue = "") @Size(max = 100) String q,
                                   @RequestParam(defaultValue = "false") boolean onlyBookmarkedGames,
                                   @AuthenticationPrincipal Jwt jwt) {
        // 공개 목록이더라도 개인화 필터는 인증이 먼저 완료되어야 한다.
        if (onlyBookmarkedGames && jwt == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "관심 게임 뉴스를 보려면 로그인해 주세요.");
        }
        Long targetAppId = gameId == null ? steamAppId : service.steamAppId(gameId);
        var result = service.list(page, size, gameId, steamAppId, q,
            onlyBookmarkedGames ? Long.parseLong(jwt.getSubject()) : null);
        if (!onlyBookmarkedGames && targetAppId != null && (steamAppId == null || steamAppId.equals(targetAppId))) {
            long requestedCount = ((long) page + 1) * size;
            scheduleCollection(targetAppId, gameName, requestedCount);
        }
        if (targetAppId != null) {
            return service.withArchiveInfo(result, gameId, steamAppId,
                !onlyBookmarkedGames && q.isBlank() && ingestion.isArchiveEnabled());
        }
        return result;
    }

    @PostMapping("/games/{id}/news/archive")
    SteamIngestionService.ArchiveResult loadOlder(@PathVariable @Positive long id,
                                                 @RequestParam(defaultValue = "20") @Min(1) @Max(50) int count) {
        return ingestion.collectOlderForGame(id, count);
    }

    private void scheduleCollection(long steamAppId, String gameName, long requestedCount) {
        if (!steamProperties.isEnabled()) return;
        if (!pendingCollections.add(steamAppId)) return;
        try {
            executor.execute(() -> {
                try {
                    long publishedCount = articles.countByStatusAndSteamAppId(Article.Status.PUBLISHED, steamAppId);
                    if (publishedCount < requestedCount) ingestion.collectForApp(steamAppId, gameName);
                }
                finally { pendingCollections.remove(steamAppId); }
            });
        } catch (RejectedExecutionException error) {
            pendingCollections.remove(steamAppId);
        }
    }

    @GetMapping("/articles/{id}")
    ArticleService.Detail detail(@PathVariable @Positive Long id) { return service.detail(id); }

    @GetMapping("/games")
    List<ArticleService.GameView> games() { return service.games(); }
}
