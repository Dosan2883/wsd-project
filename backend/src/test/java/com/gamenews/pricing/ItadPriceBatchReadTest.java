package com.gamenews.pricing;

import com.gamenews.games.Game;
import com.gamenews.games.GameRepository;
import com.gamenews.common.api.ApiException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

class ItadPriceBatchReadTest {
    private final ItadProperties properties = new ItadProperties();
    private final GameRepository games = mock(GameRepository.class);
    private final GamePriceSnapshotRepository snapshots = mock(GamePriceSnapshotRepository.class);
    private final ItadGateway gateway = mock(ItadGateway.class);
    private final ItadPriceStore store = mock(ItadPriceStore.class);
    private final ItadSyncLease lease = mock(ItadSyncLease.class);
    private final ItadOnDemandRefreshService refreshService = mock(ItadOnDemandRefreshService.class);
    private final ItadPriceQueryService queryService = new ItadPriceQueryService(properties, games, snapshots, store, refreshService);
    private final ItadPriceService service = new ItadPriceService(queryService, mock(ItadPriceSyncService.class));
    private Instant now;

    @BeforeEach void 가격캐시설정() {
        now = Instant.now();
        properties.setEnabled(true);
        properties.setApiKey("test-itad-key");
    }

    @Test void 여러게임을한번에조회하고누락가격과실제무료가격을구분한다() {
        var ids = List.of(1L, 2L, 3L, 4L);
        var paid = snapshot(1, "KR", GamePriceSnapshot.Status.AVAILABLE, quote("12000", "KRW"), now, now.plus(1, ChronoUnit.HOURS));
        var free = snapshot(2, "KR", GamePriceSnapshot.Status.AVAILABLE, quote("0", "KRW"), now, now.plus(1, ChronoUnit.HOURS));
        var noListing = snapshot(3, "KR", GamePriceSnapshot.Status.NO_LISTING, null, now, now.plus(1, ChronoUnit.HOURS));
        when(snapshots.findByGameIdInAndCountryCode(ids, "KR")).thenReturn(List.of(paid, free, noListing));

        var result = service.readBatch(ids, "KR");

        assertThat(result).containsOnlyKeys(1L, 2L, 3L, 4L);
        assertThat(result.get(1L).currentPrice()).isEqualByComparingTo("12000");
        assertThat(result.get(1L).regularPrice()).isEqualByComparingTo("20000");
        assertThat(result.get(1L).discountPercent()).isEqualTo(40);
        assertThat(result.get(1L).shopName()).isEqualTo("Steam");
        assertThat(result.get(1L).historicalLow()).isEqualByComparingTo("8000");
        assertThat(result.get(2L).status()).isEqualTo("AVAILABLE");
        assertThat(result.get(2L).currentPrice()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(result.get(3L).status()).isEqualTo("NO_LISTING");
        assertThat(result.get(3L).currentPrice()).isNull();
        assertThat(result.get(4L).status()).isEqualTo("UNMAPPED");
        assertThat(result.get(4L).currentPrice()).isNull();
        assertThat(result.get(4L).fetchedAt()).isNull();
        assertThat(result.values()).allSatisfy(price -> {
            assertThat(price.country()).isEqualTo("KR");
            assertThat(price.enabled()).isTrue();
        });
        verify(snapshots, times(1)).findByGameIdInAndCountryCode(ids, "KR");
        verify(snapshots, never()).findByGameIdAndCountryCode(anyLong(), any());
        verifyNoMoreInteractions(snapshots);
        verifyNoInteractions(games, gateway, store, lease);
    }

    @Test void 저장된정상가격과판매없음과실패와만료상태를구분한다() {
        var ids = List.of(1L, 2L, 3L, 4L, 5L, 6L);
        var records = List.of(
            snapshot(1, "KR", GamePriceSnapshot.Status.AVAILABLE, quote("12000", "KRW"), now, now.plus(1, ChronoUnit.HOURS)),
            snapshot(2, "KR", GamePriceSnapshot.Status.NO_LISTING, null, now, now.plus(1, ChronoUnit.HOURS)),
            snapshot(3, "KR", GamePriceSnapshot.Status.FAILED, null, now.minus(96, ChronoUnit.HOURS), now.minus(90, ChronoUnit.HOURS)),
            snapshot(4, "KR", GamePriceSnapshot.Status.AVAILABLE, quote("12000", "KRW"), now.minus(80, ChronoUnit.HOURS), now.minus(74, ChronoUnit.HOURS)),
            snapshot(5, "KR", GamePriceSnapshot.Status.AVAILABLE, quote("12000", "KRW"), now.minus(8, ChronoUnit.HOURS), now.minus(2, ChronoUnit.HOURS)),
            snapshot(6, "KR", GamePriceSnapshot.Status.UNMAPPED, null, now, now.plus(1, ChronoUnit.HOURS)));
        when(snapshots.findByGameIdInAndCountryCode(ids, "KR")).thenReturn(records);
        var result = service.readBatch(ids, "KR");

        assertThat(result.get(1L).status()).isEqualTo("AVAILABLE");
        assertThat(result.get(2L).status()).isEqualTo("NO_LISTING");
        assertThat(result.get(3L).status()).isEqualTo("FAILED");
        assertThat(result.get(3L).stale()).isFalse();
        assertThat(result.get(4L).status()).isEqualTo("EXPIRED");
        assertThat(result.get(4L).currentPrice()).isNull();
        assertThat(result.get(4L).stale()).isTrue();
        assertThat(result.get(5L).status()).isEqualTo("AVAILABLE");
        assertThat(result.get(5L).stale()).isTrue();
        assertThat(result.get(5L).currentPrice()).isEqualByComparingTo("12000");
        assertThat(result.get(6L).status()).isEqualTo("UNMAPPED");
        verify(snapshots, times(1)).findByGameIdInAndCountryCode(ids, "KR");
        verifyNoInteractions(gateway, store, lease);
    }

    @Test void 배치가격은영속스냅샷ID로스토어오퍼개수를함께읽는다() {
        var ids = List.of(1L);
        var cached = snapshot(1, "KR", GamePriceSnapshot.Status.AVAILABLE,
            quote("12000", "KRW"), now, now.plus(1, ChronoUnit.HOURS));
        ReflectionTestUtils.setField(cached, "id", 101L);
        when(snapshots.findByGameIdInAndCountryCode(ids, "KR")).thenReturn(List.of(cached));
        when(snapshots.countStorePrices(List.of(101L))).thenReturn(List.of(new GamePriceSnapshotRepository.StoreCount() {
            @Override public Long getSnapshotId() { return 101L; }
            @Override public long getOfferCount() { return 2; }
        }));

        var result = service.readBatch(ids, "KR");

        assertThat(result.get(1L).offerCount()).isEqualTo(2);
        assertThat(result.get(1L).offers()).isEmpty();
        verify(snapshots).findByGameIdInAndCountryCode(ids, "KR");
        verify(snapshots).countStorePrices(List.of(101L));
        verifyNoMoreInteractions(snapshots);
        verifyNoInteractions(games, gateway, store, lease);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void 비활성이거나인증키가없으면가격캐시와외부서버를조회하지않는다(boolean missingKey) {
        properties.setEnabled(missingKey);
        properties.setApiKey(missingKey ? "" : "test-itad-key");

        var result = service.readBatch(List.of(1L, 2L), "KR");

        assertThat(result).containsOnlyKeys(1L, 2L);
        assertThat(result.values()).allSatisfy(price -> {
            assertThat(price.status()).isEqualTo("UNMAPPED");
            assertThat(price.enabled()).isFalse();
            assertThat(price.currentPrice()).isNull();
            assertThat(price.fetchedAt()).isNull();
        });
        verifyNoInteractions(games, snapshots, gateway, store, lease);
    }

    @Test void 국가별로따로저장한가격을요청국가와통화에맞춰조회한다() {
        var ids = List.of(1L);
        var kr = snapshot(1, "KR", GamePriceSnapshot.Status.AVAILABLE, quote("12000", "KRW"), now, now.plus(1, ChronoUnit.HOURS));
        var us = snapshot(1, "US", GamePriceSnapshot.Status.AVAILABLE, quote("9.99", "USD"), now, now.plus(1, ChronoUnit.HOURS));
        when(snapshots.findByGameIdInAndCountryCode(ids, "KR")).thenReturn(List.of(kr));
        when(snapshots.findByGameIdInAndCountryCode(ids, "US")).thenReturn(List.of(us));

        var korean = service.readBatch(ids, " kr ").get(1L);
        var american = service.readBatch(ids, " us ").get(1L);

        assertThat(korean.country()).isEqualTo("KR");
        assertThat(korean.currency()).isEqualTo("KRW");
        assertThat(korean.currentPrice()).isEqualByComparingTo("12000");
        assertThat(american.country()).isEqualTo("US");
        assertThat(american.currency()).isEqualTo("USD");
        assertThat(american.currentPrice()).isEqualByComparingTo("9.99");
        verify(snapshots).findByGameIdInAndCountryCode(ids, "KR");
        verify(snapshots).findByGameIdInAndCountryCode(ids, "US");
        verifyNoMoreInteractions(snapshots);
        verifyNoInteractions(games, gateway, store, lease);
    }

    @Test void 빈목록은조회없이반환하되지원하지않는국가는거절한다() {
        assertThat(service.readBatch(List.of(), "KR")).isEmpty();
        assertThatThrownBy(() -> service.readBatch(List.of(), "ZZ")).isInstanceOf(ApiException.class);
        verifyNoInteractions(games, snapshots, gateway, store, lease);
    }

    private static GamePriceSnapshot snapshot(long id, String country, GamePriceSnapshot.Status status,
                                               ItadGateway.Quote quote, Instant fetchedAt, Instant expiresAt) {
        var game = mock(Game.class);
        when(game.getId()).thenReturn(id);
        var result = new GamePriceSnapshot(game, country);
        result.update(status, quote, fetchedAt, expiresAt, status == GamePriceSnapshot.Status.FAILED ? "가격 조회 실패" : null);
        return result;
    }

    private static ItadGateway.Quote quote(String amount, String currency) {
        return new ItadGateway.Quote(new BigDecimal(amount), new BigDecimal("20000"), currency, 40, 61,
            "Steam", "https://store.steampowered.com/app/570", new BigDecimal("8000"), currency);
    }
}
