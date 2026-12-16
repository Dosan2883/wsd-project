package com.gamenews.igdb;

import com.gamenews.games.GameMetadataEnrichmentService;

import com.gamenews.games.GameDetailService;

import com.gamenews.games.Game;
import com.gamenews.games.GameRepository;
import com.gamenews.ingestion.SteamAppDetailsClient;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:game-enrichment;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class GameMetadataEnrichmentIntegrationTest {
    @Autowired GameRepository games;
    @Autowired GameMetadataEnrichmentService service;
    @Autowired GameDetailService details;
    @MockitoBean IgdbGateway igdb;
    @MockitoBean SteamAppDetailsClient steam;

    @Test void 매핑된게임은IGDB를사용하고미매핑게임은스팀정보를저장한다() {
        var mapped = games.saveAndFlush(new Game("IGDB 게임", 999001L));
        var unmapped = games.saveAndFlush(new Game("Steam 게임", 999002L));
        when(igdb.available()).thenReturn(true);
        when(igdb.fetch(List.of(mapped.getSteamAppId(), unmapped.getSteamAppId()))).thenReturn(Map.of(mapped.getSteamAppId(),
            new IgdbGateway.Metadata(99901L, "IGDB 소개", LocalDate.of(2024, 12, 2), "cover12",
                List.of("전략"), List.of("PC"), null, List.of(), "IGDB Game")));
        when(steam.fetch(unmapped.getSteamAppId())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return Optional.of(new SteamAppDetailsClient.Details("스팀 소개", LocalDate.of(2025, 6, 1), List.of("어드벤처"),
                List.of("Windows"), "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/999002/header.jpg",
                "https://example.com", List.of("개발사"), List.of("배급사"), "Steam Game"));
        });

        assertThat(service.syncTargets(List.of(mapped.getId(), unmapped.getId()), true))
            .isEqualTo(new GameMetadataEnrichmentService.Result(2, 0));
        assertThat(details.detail(mapped.getId()).metadataSource()).isEqualTo(Game.MetadataSource.IGDB);
        var fallback = details.detail(unmapped.getId());
        assertThat(fallback.metadataSource()).isEqualTo(Game.MetadataSource.STEAM);
        assertThat(fallback.summary()).isEqualTo("스팀 소개");
        assertThat(fallback.developers()).extracting(GameDetailService.CompanyView::name).containsExactly("개발사");
        verify(steam, never()).fetch(mapped.getSteamAppId());

        assertThat(service.syncTargets(List.of(mapped.getId(), unmapped.getId()), true).available()).isEqualTo(2);
        verify(steam, times(1)).fetch(unmapped.getSteamAppId());
    }

    @Test void 임시이름으로저장된게임은메타데이터동기화시공식게임명으로교체된다() {
        var igdbPlaceholder = games.saveAndFlush(new Game(Game.placeholderName(999003L), 999003L));
        var steamPlaceholder = new Game(Game.placeholderName(781030L), 781030L);
        steamPlaceholder.syncSteamMetadata("기존 소개", LocalDate.of(2019, 1, 1), "[]", "[\"Windows\"]", null,
            null, null, "[]", "[]", java.time.Instant.now());
        steamPlaceholder = games.saveAndFlush(steamPlaceholder);

        when(igdb.available()).thenReturn(true);
        when(igdb.fetch(List.of(igdbPlaceholder.getSteamAppId(), steamPlaceholder.getSteamAppId()))).thenReturn(Map.of(
            igdbPlaceholder.getSteamAppId(),
            new IgdbGateway.Metadata(99903L, "IGDB 소개", LocalDate.of(2024, 1, 1), "cover13",
                List.of("RPG"), List.of("PC"), null, List.of(), "Official IGDB Title")));
        when(steam.fetch(781030L)).thenReturn(Optional.of(new SteamAppDetailsClient.Details(
            "DK 온라인 소개", LocalDate.of(2019, 2, 1), List.of("MMORPG"), List.of("Windows"),
            null, "https://example.com/dk", List.of("Masangsoft"), List.of("Masangsoft"),
            "DK Online", "DK 온라인")));

        assertThat(service.syncTargets(List.of(igdbPlaceholder.getId(), steamPlaceholder.getId()), true))
            .isEqualTo(new GameMetadataEnrichmentService.Result(2, 0));
        assertThat(details.detail(igdbPlaceholder.getId()).name()).isEqualTo("Official IGDB Title");
        assertThat(details.detail(steamPlaceholder.getId()).name()).isEqualTo("DK 온라인");
        assertThat(details.detail(steamPlaceholder.getId()).englishName()).isEqualTo("DK Online");
    }
}
