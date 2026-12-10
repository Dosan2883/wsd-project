package com.gamenews.igdb;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.articles.*;
import com.gamenews.auth.ApiException;
import com.gamenews.common.SafeUrls;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class IgdbSyncService {
    public record SyncError(long gameId, String message) {}
    public record Result(int total, int synced, int unmapped, int failed, List<SyncError> errors) {}
    private record Target(long id, long steamAppId) {}
    private static final int BATCH_SIZE = 20;
    private static final String FETCH_ERROR = "IGDB 정보를 가져오지 못했습니다. 잠시 후 다시 동기화해 주세요.";
    private static final String SAVE_ERROR = "IGDB 정보 저장에 실패했습니다. 기존 정보는 유지됩니다.";

    private final GameRepository games;
    private final CompanyRepository companies;
    private final GameCompanyRepository relations;
    private final IgdbGateway gateway;
    private final IgdbProperties properties;
    private final ObjectMapper json;
    private final TransactionTemplate read;
    private final TransactionTemplate write;
    private final AtomicBoolean running = new AtomicBoolean();

    public IgdbSyncService(GameRepository games, CompanyRepository companies, GameCompanyRepository relations,
                           IgdbGateway gateway, IgdbProperties properties, ObjectMapper json, PlatformTransactionManager transactions) {
        this.games = games;
        this.companies = companies;
        this.relations = relations;
        this.gateway = gateway;
        this.properties = properties;
        this.json = json;
        read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        write = new TransactionTemplate(transactions);
        write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Result syncAll() { return sync(null); }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Result syncOne(long id) { return sync(id); }

    public boolean isAvailable() { return gateway.available(); }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Result syncTargets(Collection<Long> gameIds, boolean skipFresh) {
        var ids = Set.copyOf(gameIds);
        if (ids.isEmpty()) return new Result(0, 0, 0, 0, List.of());
        return execute(() -> read.execute(status -> {
            // 실행권을 얻은 뒤 캐시를 읽어 직전 동기화에서 갱신한 결과를 반영한다.
            Instant now = Instant.now();
            return games.findAllById(ids).stream()
                .filter(game -> !skipFresh || needsSync(game, now))
                .sorted(Comparator.comparing(Game::getId))
                .map(game -> new Target(game.getId(), game.getSteamAppId()))
                .toList();
        }));
    }

    private boolean needsSync(Game game, Instant now) {
        var status = game.getIgdbSyncStatus();
        Instant syncedAt = game.getIgdbSyncedAt();
        return game.getEnglishName() == null || status == Game.IgdbSyncStatus.PENDING || status == Game.IgdbSyncStatus.FAILED || syncedAt == null
            || Duration.between(syncedAt, now).toHours() >= properties.getStaleHours();
    }

    private Result sync(Long id) {
        List<Target> targets = read.execute(status -> {
            List<Game> selected = id == null ? games.findAll(Sort.by("id")) : List.of(games.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GAME_NOT_FOUND", "게임을 찾을 수 없습니다.")));
            return selected.stream().map(g -> new Target(g.getId(), g.getSteamAppId())).toList();
        });
        return execute(() -> targets);
    }

    private Result execute(Supplier<List<Target>> selectTargets) {
        if (!isAvailable()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "IGDB_DISABLED", "IGDB 연동이 비활성화되어 있거나 서버 인증 정보가 설정되지 않았습니다.");
        if (!running.compareAndSet(false, true)) throw new ApiException(HttpStatus.CONFLICT, "IGDB_SYNC_RUNNING", "이미 IGDB 게임 정보를 동기화 중입니다.");
        try {
            var targets = selectTargets.get();
            int synced = 0, unmapped = 0, failed = 0;
            var errors = new ArrayList<SyncError>();
            for (int from = 0; from < targets.size(); from += BATCH_SIZE) {
                var batch = targets.subList(from, Math.min(from + BATCH_SIZE, targets.size()));
                Map<Long, IgdbGateway.Metadata> data;
                try {
                    // HTTP·토큰 발급은 트랜잭션이 없는 구간에서만 수행한다.
                    data = gateway.fetch(batch.stream().map(Target::steamAppId).toList());
                    if (data == null) throw new IllegalStateException();
                } catch (RuntimeException error) {
                    for (var target : batch) {
                        recordFailure(target, FETCH_ERROR);
                        errors.add(new SyncError(target.id(), FETCH_ERROR));
                        failed++;
                    }
                    continue;
                }
                var duplicateIds = new HashSet<Long>();
                var seen = new HashSet<Long>();
                for (var target : batch) {
                    var metadata = data.get(target.steamAppId());
                    if (metadata != null && !seen.add(metadata.igdbId())) duplicateIds.add(metadata.igdbId());
                }
                for (var target : batch) {
                    try {
                        var metadata = data.get(target.steamAppId());
                        if (metadata == null || duplicateIds.contains(metadata.igdbId())) {
                            write.executeWithoutResult(status -> game(target.id()).markIgdbUnmapped());
                            unmapped++;
                        } else {
                            boolean saved = Boolean.TRUE.equals(write.execute(status -> save(target, metadata)));
                            if (saved) synced++; else unmapped++;
                        }
                    } catch (RuntimeException error) {
                        recordFailure(target, SAVE_ERROR);
                        errors.add(new SyncError(target.id(), SAVE_ERROR));
                        failed++;
                    }
                }
            }
            return new Result(targets.size(), synced, unmapped, failed, List.copyOf(errors));
        } finally { running.set(false); }
    }

    private Game game(long id) { return games.findForUpdate(id).orElseThrow(); }

    private boolean save(Target target, IgdbGateway.Metadata metadata) {
        if (metadata.igdbId() <= 0) throw new IllegalArgumentException();
        var game = game(target.id());
        var mapped = games.findByIgdbId(metadata.igdbId());
        if (mapped.isPresent() && !mapped.get().getId().equals(game.getId())) {
            game.markIgdbUnmapped();
            return false;
        }
        Instant now = Instant.now();
        game.syncIgdb(metadata.igdbId(), clean(metadata.englishName(), 150), clean(metadata.summary(), 20000), metadata.releaseDate(), coverId(metadata.coverImageId()),
            encodeNames(json, metadata.genres(), 500), encodeNames(json, metadata.platforms(), 500), safeUrl(metadata.officialUrl()), now);

        // 같은 회사가 여러 역할로 반환되면 하나의 관계 행에 역할을 합친다.
        var unique = new LinkedHashMap<Long, IgdbGateway.CompanyData>();
        if (metadata.companies() != null) for (var item : metadata.companies()) {
            if (item == null || item.igdbCompanyId() <= 0 || clean(item.name(), 200) == null) continue;
            unique.merge(item.igdbCompanyId(), item, (a, b) -> new IgdbGateway.CompanyData(a.igdbCompanyId(), a.name(),
                a.description() != null ? a.description() : b.description(), a.websiteUrl() != null ? a.websiteUrl() : b.websiteUrl(),
                a.developer() || b.developer(), a.publisher() || b.publisher(), a.supporting() || b.supporting()));
        }
        relations.deleteForGame(game.getId());
        for (var item : unique.values()) {
            var company = companies.findByIgdbCompanyId(item.igdbCompanyId()).orElseGet(() -> new Company(item.igdbCompanyId()));
            company.update(clean(item.name(), 200), clean(item.description(), 20000), safeUrl(item.websiteUrl()), now);
            company = companies.saveAndFlush(company);
            relations.save(new GameCompany(game, company, item.developer(), item.publisher(), item.supporting()));
        }
        games.flush();
        relations.flush();
        return true;
    }

    private void recordFailure(Target target, String message) {
        // 외부 예외의 본문·메시지를 저장하거나 로그에 남기지 않는다.
        write.executeWithoutResult(status -> games.findForUpdate(target.id()).ifPresent(game -> game.markIgdbFailed(message)));
    }

    static String encodeNames(ObjectMapper json, List<String> values, int maxLength) {
        var kept = new ArrayList<String>();
        if (values != null) for (String value : values) {
            String name = clean(value, 200);
            if (name == null || kept.contains(name)) continue;
            kept.add(name);
            if (encode(json, kept).length() > maxLength) {
                kept.removeLast();
                break;
            }
        }
        return encode(json, kept);
    }
    private static String encode(ObjectMapper json, List<String> values) {
        try { return json.writeValueAsString(values); }
        catch (JsonProcessingException error) { throw new IllegalArgumentException("목록을 저장할 수 없습니다."); }
    }
    static String clean(String value, int max) {
        return value == null || value.isBlank() ? null : TextExcerpt.limit(value.strip(), max);
    }
    static String coverId(String value) { return GameMetadataFormatter.validCoverImageId(value); }
    static String safeUrl(String value) {
        return SafeUrls.https(value, 2048);
    }
}
