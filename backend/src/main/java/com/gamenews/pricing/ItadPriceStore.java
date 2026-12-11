package com.gamenews.pricing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.GameRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ItadPriceStore {
    private final GameRepository games;
    private final GamePriceSnapshotRepository snapshots;
    private final GameStorePriceRepository storePrices;
    private final ItadSyncLease lease;
    private final ObjectMapper json;

    public ItadPriceStore(GameRepository games, GamePriceSnapshotRepository snapshots, ItadSyncLease lease,
                          GameStorePriceRepository storePrices, ObjectMapper json) {
        this.games = games;
        this.snapshots = snapshots;
        this.lease = lease;
        this.storePrices = storePrices;
        this.json = json;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public GamePriceSnapshot.Status save(Long gameId, String expectedItadId, String mappedItadId, String country,
                                         GamePriceSnapshot.Status status, ItadGateway.Quote quote, List<ItadGateway.StoreOffer> offers, Instant now,
                                         Instant expiresAt, String error, String owner) {
        lease.renew(owner);
        return saveSnapshot(gameId, expectedItadId, mappedItadId, country, status, quote, offers, now, expiresAt, error, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveRefresh(long gameId, String expectedItadId, String mappedItadId, String country,
                            GamePriceSnapshot.Status status, ItadGateway.Quote quote, List<ItadGateway.StoreOffer> offers, Instant now,
                            Instant expiresAt, String error, Instant startedAt, long maxStaleHours) {
        saveSnapshot(gameId, expectedItadId, mappedItadId, country, status, quote, offers, now, expiresAt, error,
            startedAt, maxStaleHours);
    }

    private GamePriceSnapshot.Status saveSnapshot(long gameId, String expectedItadId, String mappedItadId, String country,
                                                  GamePriceSnapshot.Status status, ItadGateway.Quote quote, List<ItadGateway.StoreOffer> offers, Instant now,
                                                  Instant expiresAt, String error, Instant startedAt) {
        return saveSnapshot(gameId, expectedItadId, mappedItadId, country, status, quote, offers, now, expiresAt, error,
            startedAt, Long.MAX_VALUE);
    }

    private GamePriceSnapshot.Status saveSnapshot(long gameId, String expectedItadId, String mappedItadId, String country,
                                                  GamePriceSnapshot.Status status, ItadGateway.Quote quote, List<ItadGateway.StoreOffer> offers, Instant now,
                                                  Instant expiresAt, String error, Instant startedAt, long maxStaleHours) {
        if (status == null || (status == GamePriceSnapshot.Status.AVAILABLE) != (quote != null)) {
            throw new IllegalArgumentException("가격 상태와 상점 가격 정보가 일치하지 않습니다.");
        }
        var game = games.findForUpdate(gameId)
            .orElseThrow(() -> new IllegalStateException("가격 정보를 저장할 게임을 찾을 수 없습니다."));
        if (!Objects.equals(expectedItadId, game.getItadId()) && (mappedItadId == null || !mappedItadId.equals(game.getItadId()))) {
            throw new IllegalStateException("가격 정보를 요청한 뒤 외부 게임 번호가 변경되었습니다.");
        }
        var snapshot = snapshots.findByGameIdAndCountryCode(gameId, country).orElse(null);
        if (startedAt != null && snapshot != null) {
            boolean collectedAfterStart = !snapshot.getFetchedAt().isBefore(startedAt);
            boolean emptyResult = status == GamePriceSnapshot.Status.NO_LISTING || status == GamePriceSnapshot.Status.UNMAPPED;
            boolean staleBeyondLimit = !startedAt.isBefore(snapshot.getFetchedAt().plus(maxStaleHours,
                java.time.temporal.ChronoUnit.HOURS));
            if (collectedAfterStart || emptyResult && snapshot.getStatus() == GamePriceSnapshot.Status.AVAILABLE && !staleBeyondLimit) return status;
        }
        if (mappedItadId != null && !mappedItadId.equals(game.getItadId())) {
            if (games.existsByItadIdIgnoreCaseAndIdNot(mappedItadId, gameId)) {
                throw new IllegalStateException("외부 게임 번호가 이미 다른 게임에 연결되어 있습니다.");
            }
            game.setItadId(mappedItadId);
        }

        if (snapshot == null) snapshot = new GamePriceSnapshot(game, country);
        snapshot.update(status, quote, now, expiresAt, status == GamePriceSnapshot.Status.FAILED ? error : null);
        var saved = snapshots.save(snapshot);
        // 실패 시 기존 요약과 스토어 가격을 함께 보존한다.
        if (status != GamePriceSnapshot.Status.FAILED) replaceOffers(saved, offers);
        return status;
    }

    private void replaceOffers(GamePriceSnapshot snapshot, List<ItadGateway.StoreOffer> offers) {
        storePrices.deleteBySnapshotId(snapshot.getId());
        var rows = new ArrayList<GameStorePrice>(offers.size());
        for (var offer : offers) {
            try {
                rows.add(new GameStorePrice(snapshot, offer, json.writeValueAsString(offer.drm()), rows.size()));
            } catch (JsonProcessingException invalid) {
                throw new IllegalArgumentException("스토어 DRM 정보를 저장할 수 없습니다.", invalid);
            }
        }
        storePrices.saveAll(rows);
    }

    List<ItadGateway.StoreOffer> offers(GamePriceSnapshot snapshot) {
        return snapshot.storePrices().stream().map(price -> price.view(json)).toList();
    }
}
