package com.gamenews.pricing;

import com.gamenews.articles.GameRepository;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ItadPriceStore {
    private final GameRepository games;
    private final GamePriceSnapshotRepository snapshots;
    private final ItadSyncLease lease;

    public ItadPriceStore(GameRepository games, GamePriceSnapshotRepository snapshots, ItadSyncLease lease) {
        this.games = games;
        this.snapshots = snapshots;
        this.lease = lease;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public GamePriceSnapshot.Status save(Long gameId, String expectedItadId, String mappedItadId, String country,
                                         GamePriceSnapshot.Status status, ItadGateway.Quote quote, Instant now,
                                         Instant expiresAt, String error, String owner) {
        lease.renew(owner);
        return saveSnapshot(gameId, expectedItadId, mappedItadId, country, status, quote, now, expiresAt, error, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveRefresh(long gameId, String expectedItadId, String mappedItadId, String country,
                            GamePriceSnapshot.Status status, ItadGateway.Quote quote, Instant now,
                            Instant expiresAt, String error, Instant startedAt) {
        saveSnapshot(gameId, expectedItadId, mappedItadId, country, status, quote, now, expiresAt, error, startedAt);
    }

    private GamePriceSnapshot.Status saveSnapshot(long gameId, String expectedItadId, String mappedItadId, String country,
                                                  GamePriceSnapshot.Status status, ItadGateway.Quote quote, Instant now,
                                                  Instant expiresAt, String error, Instant startedAt) {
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
            if (collectedAfterStart || emptyResult && snapshot.getStatus() == GamePriceSnapshot.Status.AVAILABLE) return status;
        }
        if (mappedItadId != null && !mappedItadId.equals(game.getItadId())) {
            if (games.existsByItadIdIgnoreCaseAndIdNot(mappedItadId, gameId)) {
                throw new IllegalStateException("외부 게임 번호가 이미 다른 게임에 연결되어 있습니다.");
            }
            game.setItadId(mappedItadId);
        }

        if (snapshot == null) snapshot = new GamePriceSnapshot(game, country);
        snapshot.update(status, quote, now, expiresAt, status == GamePriceSnapshot.Status.FAILED ? error : null);
        snapshots.save(snapshot);
        return status;
    }
}
