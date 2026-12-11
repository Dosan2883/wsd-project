package com.gamenews.games;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.common.api.ApiException;
import com.gamenews.common.SafeUrls;
import com.gamenews.bookmarks.GameBookmarkService;
import com.gamenews.igdb.GameCompanyRepository;
import com.gamenews.igdb.IgdbSyncService;
import com.gamenews.pricing.ItadPriceService;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class GameDetailService {
    public record CompanyView(String name, String websiteUrl) {}
    public record Detail(long id, String name, String englishName, long steamAppId, Long igdbId, String summary, LocalDate releaseDate,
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
        this.games = games;
        this.relations = relations;
        this.articles = articles;
        this.json = json;
        this.prices = prices;
        this.bookmarks = bookmarks;
    }
    public Detail detail(long id) {
        return detail(id, null, null);
    }

    public Detail detail(long id, String country, Long userId) {
        var game = games.findById(id).orElseThrow(ApiException::gameNotFound);
        var developers = new ArrayList<CompanyView>();
        var publishers = new ArrayList<CompanyView>();
        var supporting = new ArrayList<CompanyView>();
        for (var relation : relations.findByGameIdOrderByIdAsc(id)) {
            var company = relation.getCompany();
            var view = new CompanyView(company.getName(), SafeUrls.https(company.getWebsiteUrl(), SafeUrls.MAX_URL_LENGTH));
            if (relation.isDeveloper()) developers.add(view);
            if (relation.isPublisher()) publishers.add(view);
            if (relation.isSupporting()) supporting.add(view);
        }
        String cover = GameMetadataFormatter.coverUrl(game.getCoverImageId(), game.getHeaderImageUrl());
        Instant syncedAt = game.getMetadataSource() == Game.MetadataSource.STEAM ? game.getSteamMetadataSyncedAt() : game.getIgdbSyncedAt();
        // 컨트롤러의 Steam 수집 경로를 거치지 않고 DB의 공개 기사만 조회한다.
        var latest = articles.listRequest(0, 5, id, null, "", null, false).page().items();
        return new Detail(id, game.getName(), game.getEnglishName(), game.getSteamAppId(), game.getIgdbId(), game.getSummary(), game.getReleaseDate(),
            cover, GameMetadataFormatter.names(json, game.getGenres()), GameMetadataFormatter.names(json, game.getPlatforms()),
            SafeUrls.https(game.getOfficialUrl(), SafeUrls.MAX_URL_LENGTH),
            game.getIgdbSyncStatus(), game.getMetadataSource(), syncedAt,
            companies(developers, game.getSteamDevelopersJson()), companies(publishers, game.getSteamPublishersJson()), supporting, latest,
            prices.read(id, country), bookmarks.isBookmarked(id, userId));
    }

    private List<CompanyView> companies(List<CompanyView> igdb, String steamNames) {
        return igdb.isEmpty() ? GameMetadataFormatter.names(json, steamNames).stream().map(name -> new CompanyView(name, null)).toList() : igdb;
    }
}
