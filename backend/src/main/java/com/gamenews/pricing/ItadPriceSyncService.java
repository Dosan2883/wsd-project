package com.gamenews.pricing;

import com.gamenews.games.Game;
import com.gamenews.games.GameRepository;
import com.gamenews.common.api.ApiException;
import com.gamenews.pricing.GamePriceSnapshot.Status;
import com.gamenews.pricing.ItadGateway.PriceResult;
import com.gamenews.pricing.ItadGateway.Quote;
import com.gamenews.pricing.ItadGateway.StoreOffer;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Batch mapping and price synchronization, kept separate from cache reads and on-demand refreshes. */
@Service
class ItadPriceSyncService {
    private static final Logger logger = LoggerFactory.getLogger(ItadPriceSyncService.class);

    private static final String LOOKUP_ERROR = "Steam 게임의 ITAD 연결을 확인하지 못했습니다.";
    private static final String PRICE_ERROR = "ITAD 가격 정보를 가져오지 못했습니다.";
    private static final String INVALID_PRICE = "ITAD 가격 응답의 필드가 올바르지 않습니다.";
    private static final String SAVE_ERROR = "ITAD 가격 정보를 저장하지 못했습니다.";
    private static final int REFRESH_COOLDOWN_SECONDS = 60;

    record Target(long id, long steamAppId, String storedItadId, String cachedItadId) {
        static Target from(Game game) {
            return new Target(game.getId(), game.getSteamAppId(), game.getItadId(), ItadGateway.normalizeId(game.getItadId()));
        }
    }
    record Outcome(Status status, Quote quote, String error, List<StoreOffer> offers) {
        Outcome(Status status, Quote quote, String error) { this(status, quote, error, List.of()); }
    }

    private final ItadProperties properties;
    private final GameRepository games;
    private final GamePriceSnapshotRepository snapshots;
    private final ItadGateway gateway;
    private final ItadPriceStore store;
    private final ItadSyncLease lease;
    private final ItadPriceQueryService queries;

    ItadPriceSyncService(ItadProperties properties, GameRepository games, GamePriceSnapshotRepository snapshots,
                         ItadGateway gateway, ItadPriceStore store, ItadSyncLease lease, ItadPriceQueryService queries) {
        this.properties = properties;
        this.games = games;
        this.snapshots = snapshots;
        this.gateway = gateway;
        this.store = store;
        this.lease = lease;
        this.queries = queries;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    ItadPriceService.SyncResult syncAll(String requestedCountry) {
        return syncTargets(null, requestedCountry, false);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    ItadPriceService.SyncResult syncTargets(Collection<Long> gameIds, String requestedCountry, boolean skipFresh) {
        return sync(gameIds, queries.resolveCountry(requestedCountry), skipFresh);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    ItadPriceService.SyncResult syncOne(long gameId, String requestedCountry) {
        return sync(List.of(gameId), queries.resolveCountry(requestedCountry), false);
    }

    private ItadPriceService.SyncResult sync(Collection<Long> gameIds, String country, boolean skipFresh) {
        requireAvailable();
        String owner = UUID.randomUUID().toString();
        if (!lease.acquire(owner)) throw new ApiException(HttpStatus.CONFLICT, "ITAD_SYNC_RUNNING", "이미 가격 정보를 동기화하고 있습니다.");
        var counts = new EnumMap<Status, Integer>(Status.class);
        int total = 0;
        try {
            List<Target> targets = gameIds == null ? games.findAll(Sort.by("id")).stream().map(Target::from).toList()
                : games.findAllById(gameIds).stream().sorted(Comparator.comparing(Game::getId)).map(Target::from).toList();
            if (gameIds != null && gameIds.size() == 1 && targets.isEmpty()) throw gameNotFound();
            for (int from = 0; from < targets.size(); from += ItadGateway.MAX_BATCH_SIZE) {
                var batch = targets.subList(from, Math.min(from + ItadGateway.MAX_BATCH_SIZE, targets.size()));
                if (skipFresh) {
                    var freshIds = freshCachedGameIds(batch.stream().map(Target::id).toList(), country, Instant.now());
                    batch = batch.stream().filter(target -> !freshIds.contains(target.id())).toList();
                }
                if (batch.isEmpty()) continue;
                total += batch.size();
                syncBatch(batch, country, owner, counts);
            }
        } finally {
            lease.release(owner);
        }
        return new ItadPriceService.SyncResult(total, counts.getOrDefault(Status.AVAILABLE, 0),
            counts.getOrDefault(Status.NO_LISTING, 0), counts.getOrDefault(Status.UNMAPPED, 0), counts.getOrDefault(Status.FAILED, 0));
    }

    private Set<Long> freshCachedGameIds(Collection<Long> gameIds, String country, Instant now) {
        Instant maxAge = now.minus(properties.getMaxStaleHours(), ChronoUnit.HOURS);
        var fresh = new HashSet<Long>();
        var cached = snapshots.findByGameIdInAndCountryCode(gameIds, country);
        var availableIds = cached.stream().filter(snapshot -> snapshot.getStatus() == Status.AVAILABLE)
            .map(GamePriceSnapshot::getId).filter(Objects::nonNull).toList();
        var snapshotsWithOffers = new HashSet<Long>();
        if (!availableIds.isEmpty()) {
            snapshots.countStorePrices(availableIds).stream().filter(count -> count.getOfferCount() > 0)
                .map(GamePriceSnapshotRepository.StoreCount::getSnapshotId).forEach(snapshotsWithOffers::add);
        }
        for (var snapshot : cached) {
            if (snapshot.getStatus() != Status.FAILED && snapshot.getFetchedAt().isAfter(maxAge)
                && now.isBefore(snapshot.getExpiresAt())
                && (snapshot.getStatus() != Status.AVAILABLE || snapshotsWithOffers.contains(snapshot.getId()))) {
                fresh.add(snapshot.gameId());
            }
        }
        return fresh;
    }

    private void syncBatch(List<Target> batch, String country, String owner, EnumMap<Status, Integer> counts) {
        var unlinkedApps = batch.stream().filter(target -> target.cachedItadId() == null).map(Target::steamAppId).toList();
        Map<Long, String> mappings = Map.of();
        boolean lookupFailed = false;
        if (!unlinkedApps.isEmpty()) {
            lease.renew(owner);
            try { mappings = unambiguousMappings(batch, gateway.lookupSteamIds(unlinkedApps)); }
            catch (ItadException error) { lookupFailed = true; }
        }

        var newMappings = mappings;
        var ids = batch.stream().map(target -> priceId(target, newMappings)).filter(Objects::nonNull).distinct().toList();
        Map<String, PriceResult> prices = Map.of();
        boolean overviewFailed = false;
        if (!ids.isEmpty()) {
            lease.renew(owner);
            try { prices = gateway.prices(ids, country); }
            catch (ItadException error) { overviewFailed = true; }
        }

        Instant now = Instant.now();
        for (var target : batch) {
            String id = priceId(target, newMappings);
            var result = outcome(id, id == null ? null : prices.get(id), lookupFailed, overviewFailed);
            var status = persist(target, newMappings.get(target.steamAppId()), country, result, now, owner);
            counts.merge(status, 1, Integer::sum);
        }
    }

    private static Map<Long, String> unambiguousMappings(List<Target> batch, Map<Long, String> matches) {
        var seen = new HashSet<String>();
        var collisions = new HashSet<String>();
        batch.stream().map(Target::cachedItadId).filter(Objects::nonNull).forEach(seen::add);
        var selected = new HashMap<Long, String>();
        for (var target : batch) {
            if (target.cachedItadId() != null) continue;
            String id = ItadGateway.normalizeId(matches.get(target.steamAppId()));
            if (id == null) continue;
            selected.put(target.steamAppId(), id);
            if (!seen.add(id)) collisions.add(id);
        }
        selected.values().removeIf(collisions::contains);
        return selected;
    }

    private static String priceId(Target target, Map<Long, String> mappings) {
        return target.cachedItadId() == null ? mappings.get(target.steamAppId()) : target.cachedItadId();
    }

    static Outcome outcome(String id, PriceResult result, boolean lookupFailed, boolean overviewFailed) {
        if (id == null) return lookupFailed ? new Outcome(Status.FAILED, null, LOOKUP_ERROR) : new Outcome(Status.UNMAPPED, null, null);
        if (overviewFailed) return new Outcome(Status.FAILED, null, PRICE_ERROR);
        if (result != null && result.error() != null) return new Outcome(Status.FAILED, null, INVALID_PRICE);
        if (result == null || result.quote() == null) return new Outcome(Status.NO_LISTING, null, null);
        return new Outcome(Status.AVAILABLE, result.quote(), null, result.offers());
    }

    private Status persist(Target target, String mapped, String country, Outcome result, Instant now, String owner) {
        var expiresAt = result.status() == Status.FAILED ? now.plusSeconds(REFRESH_COOLDOWN_SECONDS)
            : now.plus(properties.getCacheTtlMinutes(), ChronoUnit.MINUTES);
        try {
            return store.save(target.id(), target.storedItadId(), mapped, country, result.status(), result.quote(), result.offers(),
                now, expiresAt, result.error(), owner);
        } catch (DataAccessException | IllegalStateException | IllegalArgumentException error) {
            logger.warn("게임 {}의 ITAD 가격 저장 실패 ({})", target.id(), error.getClass().getSimpleName());
            try {
                store.save(target.id(), target.storedItadId(), null, country, Status.FAILED, null, List.of(), now, expiresAt, SAVE_ERROR, owner);
            } catch (DataAccessException | IllegalStateException | IllegalArgumentException fallback) {
                logger.warn("게임 {}의 ITAD 오류 상태 저장 실패 ({})", target.id(), fallback.getClass().getSimpleName());
            }
            return Status.FAILED;
        }
    }

    private void requireAvailable() {
        if (!properties.isAvailable()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ITAD_DISABLED", "ITAD 연동이 비활성화되어 있거나 서버 인증 정보가 설정되지 않았습니다.");
        }
    }

    private static ApiException gameNotFound() {
        return ApiException.gameNotFound();
    }
}
