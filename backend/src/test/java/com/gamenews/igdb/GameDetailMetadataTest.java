package com.gamenews.igdb;

import com.gamenews.games.GameDetailService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.ArticleService;
import com.gamenews.games.Game;
import com.gamenews.games.GameRepository;
import com.gamenews.bookmarks.GameBookmarkService;
import com.gamenews.pricing.ItadPriceService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GameDetailMetadataTest {
    private static final Instant STEAM_SYNCED_AT = Instant.parse("2026-12-07T00:00:00Z");
    private static final Instant IGDB_SYNCED_AT = Instant.parse("2026-12-06T00:00:00Z");
    private static final String STEAM_COVER = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/570/header.jpg";
    private final Game game = new Game("기존 게임", 570L);
    private final GameRepository games = mock(GameRepository.class);
    private final GameCompanyRepository relations = mock(GameCompanyRepository.class);
    private final ArticleService articles = mock(ArticleService.class);
    private final ItadPriceService prices = mock(ItadPriceService.class);
    private final GameBookmarkService bookmarks = mock(GameBookmarkService.class);
    private final GameDetailService service = new GameDetailService(games, relations, articles, new ObjectMapper(), prices, bookmarks);

    @BeforeEach void 저장된게임을조회하도록준비한다() {
        when(games.findById(1L)).thenReturn(Optional.of(game));
        when(relations.findByGameIdOrderByIdAsc(1L)).thenReturn(List.of());
        when(articles.listRequest(0, 5, 1L, null, "", null, false)).thenReturn(
            new ArticleService.Listing(new ArticleService.ArticlePage(List.of(), 0, 5, 0, 0, false, false, null), null));
    }

    @Test void Steam폴백은안전한커버와회사및갱신일시를반환한다() {
        saveSteam(STEAM_COVER);

        var result = service.detail(1L);
        assertThat(result.metadataSource()).isEqualTo(Game.MetadataSource.STEAM);
        assertThat(result.summary()).isEqualTo("Steam 소개");
        assertThat(result.coverUrl()).isEqualTo(STEAM_COVER);
        assertThat(result.syncedAt()).isEqualTo(STEAM_SYNCED_AT);
        assertThat(result.developers()).containsExactly(new GameDetailService.CompanyView("Steam 개발사", null));
        assertThat(result.publishers()).containsExactly(new GameDetailService.CompanyView("Steam 배급사", null));

        saveSteam("https://shared.fastly.steamstatic.com.example.org/header.jpg");
        assertThat(service.detail(1L).coverUrl()).isNull();
    }

    @Test void IGDB에저장된정보를보존하고누락된회사역할에만Steam정보를사용한다() {
        game.syncIgdb(2963L, null, "IGDB 소개", LocalDate.of(2013, 7, 9), "co_test", "[\"전략\"]", "[\"PC\"]",
            "https://example.com/igdb", IGDB_SYNCED_AT);
        var developer = new Company(100L);
        developer.update("IGDB 개발사", null, "https://example.com/company", IGDB_SYNCED_AT);
        when(relations.findByGameIdOrderByIdAsc(1L)).thenReturn(List.of(new GameCompany(game, developer, true, false, false)));
        game.markIgdbUnmapped();
        saveSteam(STEAM_COVER);

        var result = service.detail(1L);
        assertThat(result.metadataSource()).isEqualTo(Game.MetadataSource.IGDB);
        assertThat(result.syncedAt()).isEqualTo(IGDB_SYNCED_AT);
        assertThat(result.summary()).isEqualTo("IGDB 소개");
        assertThat(result.coverUrl()).isEqualTo("https://images.igdb.com/igdb/image/upload/t_cover_big/co_test.jpg");
        assertThat(result.developers()).containsExactly(new GameDetailService.CompanyView("IGDB 개발사", "https://example.com/company"));
        assertThat(result.publishers()).containsExactly(new GameDetailService.CompanyView("Steam 배급사", null));
    }

    private void saveSteam(String cover) {
        game.syncSteamMetadata("Steam 소개", null, "[\"액션\"]", "[\"Windows\"]", null, cover, "https://example.com/steam",
            "[\"Steam 개발사\"]", "[\"Steam 배급사\"]", STEAM_SYNCED_AT);
    }
}
