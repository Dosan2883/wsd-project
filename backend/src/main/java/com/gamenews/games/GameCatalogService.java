package com.gamenews.games;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.common.api.ApiException;
import com.gamenews.common.text.SearchPatterns;
import com.gamenews.bookmarks.GameBookmarkService;
import com.gamenews.pricing.ItadPriceService;
import com.gamenews.pricing.ItadProperties;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class GameCatalogService {
    public record Item(long id, String name, String englishName, long steamAppId, String coverUrl, List<String> genres,
                       LocalDate releaseDate, Game.MetadataSource metadataSource, long publishedArticleCount,
                       ItadPriceService.PriceView price, boolean bookmarked) {}
    public record CatalogPage(List<Item> items, int page, int size, long totalElements, int totalPages) {}

    private final GameRepository games;
    private final ArticleRepository articles;
    private final ItadPriceService prices;
    private final ItadProperties priceProperties;
    private final GameBookmarkService bookmarks;
    private final ObjectMapper json;

    public GameCatalogService(GameRepository games, ArticleRepository articles, ItadPriceService prices,
                               ItadProperties priceProperties, GameBookmarkService bookmarks, ObjectMapper json) {
        this.games = games;
        this.articles = articles;
        this.prices = prices;
        this.priceProperties = priceProperties;
        this.bookmarks = bookmarks;
        this.json = json;
    }

    public CatalogPage list(int page, int size, String query, String genre, boolean onSale,
                             String sort, String requestedCountry, Long userId) {
        if (!Set.of("news_desc", "name_asc", "release_desc").contains(sort)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "지원하지 않는 게임 정렬 방식입니다.");
        }
        String country = prices.resolveCountry(requestedCountry);
        var result = games.findCatalogPage(SearchPatterns.contains(query), genre.isBlank() ? "" : SearchPatterns.contains(genre), onSale, country,
            priceProperties.isAvailable(), Instant.now().minus(priceProperties.getMaxStaleHours(), ChronoUnit.HOURS),
            sort, PageRequest.of(page, size));
        var ids = result.getContent().stream().map(Game::getId).toList();
        var priceViews = prices.readBatch(ids, country);
        var saved = bookmarks.bookmarkedGameIds(userId, ids);
        var counts = new HashMap<Long, Long>();
        if (!ids.isEmpty()) {
            for (var count : articles.countPublishedByGameIdIn(ids, Article.Status.PUBLISHED)) {
                counts.put(count.getGameId(), count.getArticleCount());
            }
        }
        var items = result.getContent().stream().map(game -> new Item(game.getId(), game.getName(), game.getEnglishName(), game.getSteamAppId(),
            GameMetadataFormatter.coverUrl(game.getCoverImageId(), game.getHeaderImageUrl()),
            GameMetadataFormatter.names(json, game.getGenres()), game.getReleaseDate(), game.getMetadataSource(),
            counts.getOrDefault(game.getId(), 0L), priceViews.get(game.getId()), saved.contains(game.getId()))).toList();
        return new CatalogPage(items, page, size, result.getTotalElements(), result.getTotalPages());
    }

}
