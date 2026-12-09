package com.gamenews.igdb;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.auth.ApiException;
import com.gamenews.bookmarks.GameBookmarkService;
import com.gamenews.ingestion.SteamContent;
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
    public record Item(long id, String name, long steamAppId, String coverUrl, List<String> genres,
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
        this.games = games; this.articles = articles; this.prices = prices;
        this.priceProperties = priceProperties; this.bookmarks = bookmarks; this.json = json;
    }

    public CatalogPage list(int page, int size, String query, String genre, boolean onSale,
                             String sort, String requestedCountry, Long userId) {
        if (!Set.of("news_desc", "name_asc", "release_desc").contains(sort)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "지원하지 않는 게임 정렬 방식입니다.");
        }
        String country = prices.resolveCountry(requestedCountry);
        var result = games.findCatalogPage(pattern(query), genre.isBlank() ? "" : pattern(genre), onSale, country,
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
        var items = result.getContent().stream().map(game -> new Item(game.getId(), game.getName(), game.getSteamAppId(),
            cover(game), genres(game.getGenres()), game.getReleaseDate(), game.getMetadataSource(),
            counts.getOrDefault(game.getId(), 0L), priceViews.get(game.getId()), saved.contains(game.getId()))).toList();
        return new CatalogPage(items, page, size, result.getTotalElements(), result.getTotalPages());
    }

    private static String pattern(String input) {
        return "%" + input.strip().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private static String cover(Game game) {
        String id = IgdbSyncService.coverId(game.getCoverImageId());
        return id == null ? SteamContent.safeImage(game.getHeaderImageUrl())
            : "https://images.igdb.com/igdb/image/upload/t_cover_big/" + id + ".jpg";
    }

    private List<String> genres(String stored) {
        if (stored == null) return List.of();
        try {
            var node = json.readTree(stored);
            if (node == null || !node.isArray()) return List.of();
            var values = new ArrayList<String>();
            for (var item : node) if (item.isTextual() && !item.asText().isBlank()) values.add(item.asText());
            return values;
        } catch (java.io.IOException error) { return List.of(); }
    }
}
