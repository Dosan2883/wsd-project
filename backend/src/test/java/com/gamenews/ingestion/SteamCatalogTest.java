package com.gamenews.ingestion;

import com.gamenews.games.Game;
import com.gamenews.games.GameRepository;
import com.gamenews.articles.SourceRepository;
import com.gamenews.common.api.ApiException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SteamCatalogTest {
    private final Map<Long, Game> registered = new HashMap<>();
    private final GameRepository games = mock(GameRepository.class);
    private final SteamStoreSearch search = mock(SteamStoreSearch.class);
    private final SteamCatalog catalog = new SteamCatalog(mock(SourceRepository.class), games, search);

    @BeforeEach void 저장소를준비한다() {
        when(games.findAll(any(Sort.class))).thenAnswer(call -> List.copyOf(registered.values()));
        when(games.findBySteamAppId(anyLong())).thenAnswer(call -> Optional.ofNullable(registered.get(call.getArgument(0))));
        when(games.saveAndFlush(any(Game.class))).thenAnswer(call -> {
            Game game = call.getArgument(0);
            registered.put(game.getSteamAppId(), game);
            return game;
        });
        when(games.count()).thenAnswer(call -> (long) registered.size());
    }

    @Test void 기존게임을보존하고중복을제외해목표수까지만추가한다() {
        var existing = new Game("기존 이름", 730L);
        registered.put(730L, existing);
        when(search.search("", 0)).thenReturn(new SteamStoreSearch.StorePage(List.of(
            new SteamStoreSearch.StoreGame(730, "검색 이름"), new SteamStoreSearch.StoreGame(230410, "Warframe")), 0, 100, true));
        when(search.search("", 1)).thenReturn(new SteamStoreSearch.StorePage(List.of(
            new SteamStoreSearch.StoreGame(230410, "Warframe"), new SteamStoreSearch.StoreGame(236390, "War Thunder"),
            new SteamStoreSearch.StoreGame(1623730, "Palworld"), new SteamStoreSearch.StoreGame(548430, "Deep Rock Galactic")), 1, 100, true));

        assertThat(catalog.ensureCatalogPool(8)).isEqualTo(8);
        assertThat(registered).containsEntry(730L, existing).containsKeys(230410L, 236390L, 1623730L).doesNotContainKey(548430L);

        assertThat(catalog.ensureCatalogPool(8)).isEqualTo(8);
        verify(search).search("", 0);
        verify(search).search("", 1);
    }

    @Test void 검색실패시기본게임과확장시드를등록한다() {
        var unavailable = new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "STEAM_STORE_UNAVAILABLE", "상점 조회 실패");
        when(search.search("", 0)).thenThrow(unavailable);
        when(search.search("", 1)).thenThrow(unavailable);

        assertThat(catalog.ensureCatalogPool(50)).isEqualTo(35);
        assertThat(registered).containsKeys(730L, 570L, 578080L, 1245620L, 1086940L, 440L, 252490L, 1938090L);
    }

    @Test void 임시이름으로등록된게임은공식이름이전달되면교체된다() {
        var placeholder = new Game(Game.placeholderName(781030L), 781030L);
        registered.put(781030L, placeholder);

        var updated = catalog.game(781030L, "DK Online");
        assertThat(updated.getName()).isEqualTo("DK Online");
    }
}
