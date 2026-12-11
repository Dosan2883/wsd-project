package com.gamenews.articles;

import com.gamenews.common.text.SearchPatterns;

import com.gamenews.games.GameRepository;

import com.gamenews.games.Game;

import com.gamenews.common.api.ApiException;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ArticleService {
    public record GameView(Long id, String name, Long steamAppId, String englishName) {
        static GameView from(Game game) {
            return game == null ? null : new GameView(game.getId(), game.getName(), game.getSteamAppId(), game.getEnglishName());
        }
    }
    public record SourceView(String code, String name) {}
    public record Summary(Long id, String title, String excerpt, GameView game, SourceView source, Instant publishedAt, String thumbnailUrl) {}
    public record Detail(Long id, String title, String body, GameView game, SourceView source, String originalUrl,
                         Instant publishedAt, Instant createdAt, String excerpt, String thumbnailUrl,
                         Article.BodyFormat bodyFormat, String bodyBbcode) {}
    public record ArticlePage(List<Summary> items, int page, int size, long totalElements, int totalPages,
                              boolean archiveExhausted, boolean canLoadOlder, Long archiveGameId) {}
    public record Listing(ArticlePage page, Long steamAppId) {}

    private final ArticleRepository articles;
    private final GameRepository games;
    public ArticleService(ArticleRepository articles, GameRepository games) {
        this.articles = articles;
        this.games = games;
    }

    private ArticlePage list(int page, int size, Long gameId, Long steamAppId, String query, Long bookmarkedByUserId) {
        String pattern = SearchPatterns.contains(query);
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.desc("id")));
        var result = bookmarkedByUserId == null
            ? articles.findPublicPage(Article.Status.PUBLISHED, gameId, steamAppId, pattern, pageable)
            : articles.findBookmarkedPublicPage(Article.Status.PUBLISHED, gameId, steamAppId, pattern, bookmarkedByUserId, pageable);
        var items = result.map(article -> new Summary(article.getId(), article.getTitle(), article.getExcerpt(),
            GameView.from(article.getGame()), source(article), article.getPublishedAt(), article.getThumbnailUrl())).getContent();
        return new ArticlePage(items, page, size, result.getTotalElements(), result.getTotalPages(), false, false, null);
    }

    public Listing listRequest(int page, int size, Long gameId, Long steamAppId, String query, Long bookmarkedByUserId,
                               boolean archiveEnabled) {
        Game selected = gameId == null ? (steamAppId == null ? null : games.findBySteamAppId(steamAppId).orElse(null))
            : games.findById(gameId).orElse(null);
        Long targetAppId = gameId == null ? steamAppId : selected == null ? null : selected.getSteamAppId();
        var result = list(page, size, gameId, steamAppId, query, bookmarkedByUserId);
        if (selected != null && (steamAppId == null || steamAppId.equals(selected.getSteamAppId()))) {
            result = new ArticlePage(result.items(), result.page(), result.size(), result.totalElements(), result.totalPages(),
                selected.isArchiveExhausted(), archiveEnabled && !selected.isArchiveExhausted(), selected.getId());
        }
        return new Listing(result, targetAppId);
    }

    public Detail detail(Long id) {
        var article = articles.findByIdAndStatus(id, Article.Status.PUBLISHED)
            .orElseThrow(ApiException::articleNotFound);
        return new Detail(article.getId(), article.getTitle(), article.getBody(), GameView.from(article.getGame()),
            source(article), article.getOriginalUrl(), article.getPublishedAt(), article.getCreatedAt(), article.getExcerpt(), article.getThumbnailUrl(),
            article.getBodyFormat(), article.getBodyBbcode());
    }

    public List<GameView> games() {
        return games.findAllProjectedByOrderByNameAsc().stream()
            .map(game -> new GameView(game.getId(), game.getName(), game.getSteamAppId(), game.getEnglishName())).toList();
    }
    private static SourceView source(Article article) { return new SourceView(article.getSource().getCode(), article.getSource().getName()); }
}
