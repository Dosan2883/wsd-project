package com.gamenews.pricing;

import com.gamenews.articles.Game;
import com.gamenews.articles.GameRepository;
import com.gamenews.auth.ApiException;
import com.gamenews.pricing.GamePriceSnapshot.Status;
import com.gamenews.pricing.ItadGateway.PriceResult;
import com.gamenews.pricing.ItadGateway.Quote;
import com.gamenews.pricing.ItadGateway.StoreOffer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ItadPriceService {
    private static final String LOOKUP_ERROR = "Steam 게임의 ITAD 연결을 확인하지 못했습니다.";
    private static final String PRICE_ERROR = "ITAD 가격 정보를 가져오지 못했습니다.";
    private static final String INVALID_PRICE = "ITAD 가격 응답의 필드가 올바르지 않습니다.";
    private static final String SAVE_ERROR = "ITAD 가격 정보를 저장하지 못했습니다.";
    private static final int REFRESH_TIMEOUT_MS = 5000;
    private static final int REFRESH_COOLDOWN_SECONDS = 60;

    public record PriceView(long gameId, String country, String status, BigDecimal currentPrice, BigDecimal regularPrice,
                            String currency, Integer discountPercent, String shopName, String dealUrl,
                            BigDecimal historicalLow, String historicalLowCurrency, Instant fetchedAt, boolean stale, boolean enabled,
                            int offerCount, List<StoreOffer> offers) {}
    public record SyncResult(int total, int available, int noListing, int unmapped, int failed) {}
    public record PriceCountry(String code, String currency) {}
    public record PriceCountries(boolean enabled, String defaultCountry, List<PriceCountry> countries) {}

    private record Target(long id, long steamAppId, String storedItadId, String cachedItadId) {
        static Target from(Game game) {
            return new Target(game.getId(), game.getSteamAppId(), game.getItadId(), ItadGateway.normalizeId(game.getItadId()));
        }
    }

    private record Outcome(Status status, Quote quote, String error, List<StoreOffer> offers) {
        Outcome(Status status, Quote quote, String error) { this(status, quote, error, List.of()); }
    }
    private record GameCountryKey(long gameId, String country) {}

    private final ItadProperties properties;
    private final GameRepository games;
    private final GamePriceSnapshotRepository snapshots;
    private final ItadGateway gateway;
    private final ItadPriceStore store;
    private final ItadSyncLease lease;
    private final Executor refreshExecutor;
    private final Semaphore refreshSlots = new Semaphore(4);
    private final Map<GameCountryKey, CompletableFuture<PriceView>> refreshes = new HashMap<>();
    private final Map<GameCountryKey, Instant> retryAfter = new HashMap<>();

    ItadPriceService(ItadProperties properties, GameRepository games, GamePriceSnapshotRepository snapshots,
                     ItadGateway gateway, ItadPriceStore store, ItadSyncLease lease,
                     @Qualifier("itadRefreshExecutor") Executor refreshExecutor) {
        this.properties = properties;
        this.games = games;
        this.snapshots = snapshots;
        this.gateway = gateway;
        this.store = store;
        this.lease = lease;
        this.refreshExecutor = refreshExecutor;
    }

    public PriceCountries countries() {
        var countries = properties.getAllowedCountries().stream().map(code -> new PriceCountry(code, properties.currencyFor(code))).toList();
        return new PriceCountries(properties.isAvailable(), properties.getDefaultCountry(), countries);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PriceView read(long gameId, String requestedCountry) {
        String country = country(requestedCountry);
        var target = games.findById(gameId).map(Target::from).orElseThrow(ItadPriceService::gameNotFound);
        if (!properties.isAvailable()) return empty(gameId, country, Status.UNMAPPED.name(), null, false, false);

        var key = new GameCountryKey(gameId, country);
        var snapshot = findSnapshot(key);
        Instant now = Instant.now();
        if (isFreshDetail(snapshot, now)) return view(gameId, country, snapshot, now, true, 0);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REFRESH_TIMEOUT_MS);
        var refresh = startRefresh(key, target, deadline);
        if (refresh != null) {
            try {
                return refresh.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException ignored) {
                // 가격 갱신이 끝나지 않아도 현재 표시 가능한 캐시를 반환한다.
            }
        }
        return view(gameId, country, snapshot, Instant.now(), true, 0);
    }

    private CompletableFuture<PriceView> startRefresh(GameCountryKey key, Target target, long deadline) {
        CompletableFuture<PriceView> refresh;
        synchronized (refreshes) {
            var existing = refreshes.get(key);
            if (existing != null) return existing;
            Instant now = Instant.now();
            if (now.isBefore(retryAfter.getOrDefault(key, Instant.MIN)) || !refreshSlots.tryAcquire()) return null;
            retryAfter.values().removeIf(until -> !now.isBefore(until));
            refresh = new CompletableFuture<>();
            refreshes.put(key, refresh);
        }
        try {
            refreshExecutor.execute(() -> refresh(key, target, deadline, refresh));
        } catch (RuntimeException | Error error) {
            finishRefresh(key, true);
            refresh.completeExceptionally(error);
        }
        return refresh;
    }

    private void refresh(GameCountryKey key, Target target, long deadline, CompletableFuture<PriceView> future) {
        boolean backoff = true;
        try {
            Instant startedAt = Instant.now();
            var snapshot = findSnapshot(key);
            if (isFreshDetail(snapshot, startedAt)) {
                backoff = false;
                future.complete(view(key.gameId(), key.country(), snapshot, startedAt, true, 0));
                return;
            }

            String mapped = null;
            String id = target.cachedItadId();
            Outcome result;
            try {
                if (id == null) {
                    mapped = ItadGateway.normalizeId(gateway.lookupSteamIds(List.of(target.steamAppId()), remainingMillis(deadline))
                        .get(target.steamAppId()));
                    id = mapped;
                }
                var quote = id == null ? null : gateway.prices(List.of(id), key.country(), remainingMillis(deadline)).get(id);
                result = outcome(id, quote, false, false);
            } catch (ItadException error) {
                result = outcome(id, null, id == null, id != null);
            }

            Instant now = Instant.now();
            var expires = result.status() == Status.FAILED ? now.plusSeconds(REFRESH_COOLDOWN_SECONDS)
                : now.plus(properties.getCacheTtlMinutes(), ChronoUnit.MINUTES);
            store.saveRefresh(key.gameId(), target.storedItadId(), mapped, key.country(), result.status(), result.quote(), result.offers(),
                now, expires, result.error(), startedAt, properties.getMaxStaleHours());
            var updated = findSnapshot(key);
            backoff = result.status() != Status.AVAILABLE;
            future.complete(view(key.gameId(), key.country(), updated, Instant.now(), true, 0));
        } catch (Throwable error) {
            LoggerFactory.getLogger(getClass()).warn("게임 {}의 ITAD 단건 가격 갱신 실패 ({})", key.gameId(), error.getClass().getSimpleName());
            future.completeExceptionally(error);
            if (error instanceof Error fatal) throw fatal;
        } finally {
            finishRefresh(key, backoff);
        }
    }

    private void finishRefresh(GameCountryKey key, boolean backoff) {
        synchronized (refreshes) {
            if (backoff) retryAfter.put(key, Instant.now().plusSeconds(REFRESH_COOLDOWN_SECONDS));
            refreshes.remove(key);
            refreshSlots.release();
        }
    }

    private GamePriceSnapshot findSnapshot(GameCountryKey key) {
        return snapshots.findWithStorePrices(key.gameId(), key.country()).orElse(null);
    }

    private boolean isFreshDetail(GamePriceSnapshot snapshot, Instant now) {
        // V16 전에 수집한 정상 스냅샷은 상세를 열 때 스토어 목록을 함께 채운다.
        return snapshot != null && snapshot.getStatus() != Status.FAILED && now.isBefore(snapshot.getExpiresAt())
            && (snapshot.getStatus() != Status.AVAILABLE || !snapshot.storePrices().isEmpty());
    }

    private static int remainingMillis(long deadline) {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
        if (remaining <= 0) throw new ItadException("ITAD 단건 요청 시간이 초과되었습니다.");
        return (int) remaining;
    }

    /** 저장된 가격만 일괄 조회하며 외부 API나 게임별 반복 쿼리를 실행하지 않는다. */
    @Transactional(readOnly = true)
    public Map<Long, PriceView> readBatch(Collection<Long> gameIds, String requestedCountry) {
        String country = country(requestedCountry);
        var result = new HashMap<Long, PriceView>();
        if (gameIds.isEmpty()) return result;
        boolean enabled = properties.isAvailable();
        for (Long id : gameIds) result.put(id, empty(id, country, Status.UNMAPPED.name(), null, false, enabled));
        if (!enabled) return result;
        Instant now = Instant.now();
        var cached = snapshots.findByGameIdInAndCountryCode(gameIds, country);
        var snapshotIds = cached.stream().filter(snapshot -> snapshot.getStatus() == Status.AVAILABLE)
            .map(GamePriceSnapshot::getId).filter(Objects::nonNull).toList();
        var counts = new HashMap<Long, Integer>();
        if (!snapshotIds.isEmpty()) {
            for (var count : snapshots.countStorePrices(snapshotIds)) {
                counts.put(count.getSnapshotId(), Math.toIntExact(count.getOfferCount()));
            }
        }
        for (var snapshot : cached) {
            result.put(snapshot.gameId(), view(snapshot.gameId(), country, snapshot, now, false, counts.getOrDefault(snapshot.getId(), 0)));
        }
        return result;
    }

    private PriceView view(long gameId, String country, GamePriceSnapshot snapshot, Instant now, boolean includeOffers, int offerCount) {
        if (snapshot == null) return empty(gameId, country, Status.UNMAPPED.name(), null, false, true);
        var fetchedAt = snapshot.getFetchedAt();
        var status = snapshot.getStatus();
        boolean stale = status != Status.FAILED && !now.isBefore(snapshot.getExpiresAt());
        if (status != Status.FAILED && !now.isBefore(fetchedAt.plus(properties.getMaxStaleHours(), ChronoUnit.HOURS))) {
            return empty(gameId, country, "EXPIRED", fetchedAt, true, true);
        }
        if (status != Status.AVAILABLE) return empty(gameId, country, status.name(), fetchedAt, stale, true);
        List<StoreOffer> offers = includeOffers ? store.offers(snapshot) : List.of();
        return new PriceView(gameId, country, status.name(), snapshot.getCurrentPrice(), snapshot.getRegularPrice(),
            snapshot.getCurrency(), snapshot.getDiscountPercent(), snapshot.getShopName(), snapshot.getDealUrl(),
            snapshot.getHistoricalLow(), snapshot.getHistoricalLowCurrency(), fetchedAt, stale, true,
            includeOffers ? offers.size() : offerCount, offers);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SyncResult syncAll(String requestedCountry) {
        return syncTargets(null, requestedCountry, false);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SyncResult syncTargets(Collection<Long> gameIds, String requestedCountry, boolean skipFresh) {
        return sync(gameIds, country(requestedCountry), skipFresh);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SyncResult syncOne(long gameId, String requestedCountry) {
        return sync(List.of(gameId), country(requestedCountry), false);
    }

    private SyncResult sync(Collection<Long> gameIds, String country, boolean skipFresh) {
        requireAvailable();
        String owner = UUID.randomUUID().toString();
        if (!lease.acquire(owner)) {
            throw new ApiException(HttpStatus.CONFLICT, "ITAD_SYNC_RUNNING", "이미 가격 정보를 동기화하고 있습니다.");
        }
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
        return new SyncResult(total, counts.getOrDefault(Status.AVAILABLE, 0), counts.getOrDefault(Status.NO_LISTING, 0),
            counts.getOrDefault(Status.UNMAPPED, 0), counts.getOrDefault(Status.FAILED, 0));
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
        // 외부 요청은 트랜잭션 밖에서 실행한다. 조회에 성공한 게임은 항목별로 저장한다.
        var unlinkedApps = batch.stream().filter(target -> target.cachedItadId() == null).map(Target::steamAppId).toList();
        Map<Long, String> mappings = Map.of();
        boolean lookupFailed = false;
        if (!unlinkedApps.isEmpty()) {
            lease.renew(owner);
            try {
                mappings = unambiguousMappings(batch, gateway.lookupSteamIds(unlinkedApps));
            } catch (ItadException error) {
                lookupFailed = true;
            }
        }

        var newMappings = mappings;
        var ids = batch.stream().map(target -> priceId(target, newMappings)).filter(Objects::nonNull).distinct().toList();
        Map<String, PriceResult> prices = Map.of();
        boolean overviewFailed = false;
        if (!ids.isEmpty()) {
            lease.renew(owner);
            try {
                prices = gateway.prices(ids, country);
            } catch (ItadException error) {
                overviewFailed = true;
            }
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

    private static Outcome outcome(String id, PriceResult result, boolean lookupFailed, boolean overviewFailed) {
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
            var logger = LoggerFactory.getLogger(getClass());
            logger.warn("게임 {}의 ITAD 가격 저장 실패 ({})", target.id(), error.getClass().getSimpleName());
            try {
                store.save(target.id(), target.storedItadId(), null, country, Status.FAILED, null, List.of(), now, expiresAt, SAVE_ERROR, owner);
            } catch (DataAccessException | IllegalStateException | IllegalArgumentException fallback) {
                logger.warn("게임 {}의 ITAD 오류 상태 저장 실패 ({})", target.id(), fallback.getClass().getSimpleName());
            }
            return Status.FAILED;
        }
    }

    public String resolveCountry(String requested) { return country(requested); }

    private String country(String requested) {
        String selected = requested == null ? properties.getDefaultCountry() : requested.strip().toUpperCase(Locale.ROOT);
        if (!properties.getAllowedCountries().contains(selected)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_PRICE_COUNTRY", "지원하지 않는 가격 조회 국가입니다.");
        }
        return selected;
    }

    private void requireAvailable() {
        if (!properties.isAvailable()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ITAD_DISABLED", "ITAD 연동이 비활성화되어 있거나 서버 인증 정보가 설정되지 않았습니다.");
        }
    }

    private static PriceView empty(long id, String country, String status, Instant fetchedAt, boolean stale, boolean enabled) {
        return new PriceView(id, country, status, null, null, null, null, null, null, null, null, fetchedAt, stale, enabled, 0, List.of());
    }

    private static ApiException gameNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "게임을 찾을 수 없습니다.");
    }
}
