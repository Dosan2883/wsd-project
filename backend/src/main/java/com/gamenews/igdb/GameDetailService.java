package com.gamenews.igdb;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.auth.ApiException;
import com.gamenews.bookmarks.GameBookmarkService;
import com.gamenews.ingestion.SteamContent;
import com.gamenews.pricing.ItadPriceService;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class GameDetailService {
    public record CompanyView(String name, String websiteUrl) {}
    public record Detail(long id, String name, long steamAppId, Long igdbId, String summary, LocalDate releaseDate,
                         String coverUrl, List<String> genres, List<String> platforms, String officialUrl,
                         Game.IgdbSyncStatus syncStatus, Game.MetadataSource metadataSource, Instant syncedAt, List<CompanyView> developers,
                         List<CompanyView> publishers, List<CompanyView> supporting, List<ArticleService.Summary> latestNews,
                         ItadPriceService.PriceView price, boolean bookmarked) {}
    private final GameRepository games;
    private final GameCompanyRepository relations;
    private final ArticleService articles;
    private final ObjectMapper json;
    private final ItadPriceService prices;
    private final GameBookmarkService bookmarks;

    public GameDetailService(GameRepository games, GameCompanyRepository relations, ArticleService articles, ObjectMapper json,
                             ItadPriceService prices, GameBookmarkService bookmarks) {
        this.games = games; this.relations = relations; this.articles = articles; this.json = json;
        this.prices = prices; this.bookmarks = bookmarks;
    }
    public Detail detail(long id) {
        return detail(id, null, null);
    }

    public Detail detail(long id, String country, Long userId) {
        var game = games.findById(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "게임을 찾을 수 없습니다."));
        var developers = new ArrayList<CompanyView>(); var publishers = new ArrayList<CompanyView>(); var supporting = new ArrayList<CompanyView>();
        for (var relation : relations.findByGameIdOrderByIdAsc(id)) {
            var company = relation.getCompany();
            var view = new CompanyView(company.getName(), IgdbSyncService.safeUrl(company.getWebsiteUrl()));
            if (relation.isDeveloper()) developers.add(view);
            if (relation.isPublisher()) publishers.add(view);
            if (relation.isSupporting()) supporting.add(view);
        }
        String imageId = IgdbSyncService.coverId(game.getCoverImageId());
        String cover = imageId == null ? SteamContent.safeImage(game.getHeaderImageUrl())
            : "https://images.igdb.com/igdb/image/upload/t_cover_big/" + imageId + ".jpg";
        Instant syncedAt = game.getMetadataSource() == Game.MetadataSource.STEAM ? game.getSteamMetadataSyncedAt() : game.getIgdbSyncedAt();
        // 컨트롤러의 Steam 수집 경로를 거치지 않고 DB의 공개 기사만 조회한다.
        var latest = articles.list(0, 5, id, null, "").items();
        return new Detail(id, game.getName(), game.getSteamAppId(), game.getIgdbId(), game.getSummary(), game.getReleaseDate(),
            cover, names(game.getGenres()), names(game.getPlatforms()), IgdbSyncService.safeUrl(game.getOfficialUrl()),
            game.getIgdbSyncStatus(), game.getMetadataSource(), syncedAt,
            companies(developers, game.getSteamDevelopersJson()), companies(publishers, game.getSteamPublishersJson()), supporting, latest,
            prices.read(id, country), bookmarks.isBookmarked(id, userId));
    }

    private List<CompanyView> companies(List<CompanyView> igdb, String steamNames) {
        return igdb.isEmpty() ? names(steamNames).stream().map(name -> new CompanyView(name, null)).toList() : igdb;
    }
    private List<String> names(String stored) {
        if (stored == null) return List.of();
        try {
            var node = json.readTree(stored);
            if (node == null || !node.isArray()) return List.of();
            var result = new ArrayList<String>();
            for (var item : node) if (item.isTextual() && !item.asText().isBlank()) result.add(item.asText());
            return result;
        } catch (java.io.IOException error) { return List.of(); }
    }
}
