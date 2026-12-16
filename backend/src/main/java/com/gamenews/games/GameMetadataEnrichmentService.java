package com.gamenews.games;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.json.JsonStringList;
import com.gamenews.games.Game;
import com.gamenews.games.GameRepository;
import com.gamenews.common.api.ApiException;
import com.gamenews.ingestion.SteamAppDetailsClient;
import com.gamenews.igdb.IgdbProperties;
import com.gamenews.igdb.IgdbSyncService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class GameMetadataEnrichmentService {
    public record Result(int available, int failed) {}

    private static final Logger logger = LoggerFactory.getLogger(GameMetadataEnrichmentService.class);

    private final GameRepository games;
    private final IgdbSyncService igdb;
    private final IgdbProperties properties;
    private final SteamAppDetailsClient steam;
    private final ObjectMapper json;
    private final TransactionTemplate write;
    private final Set<Long> runningGames = ConcurrentHashMap.newKeySet();
    private final Object igdbExecution = new Object();

    public GameMetadataEnrichmentService(GameRepository games, IgdbSyncService igdb, IgdbProperties properties,
                                         SteamAppDetailsClient steam, ObjectMapper json, PlatformTransactionManager transactions) {
        this.games = games;
        this.igdb = igdb;
        this.properties = properties;
        this.steam = steam;
        this.json = json;
        write = new TransactionTemplate(transactions);
        write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Result syncTargets(Collection<Long> gameIds, boolean skipFresh) {
        var selected = gameIds.stream().filter(Objects::nonNull).distinct().filter(runningGames::add).toList();
        if (selected.isEmpty()) return new Result(0, 0);
        try {
            boolean igdbAvailable = igdb.isAvailable();
            if (igdbAvailable) syncIgdb(selected, skipFresh);
            int available = 0;
            int failed = 0;
            var targets = games.findAllById(selected).stream().sorted(Comparator.comparing(Game::getId)).toList();
            Instant now = Instant.now();
            for (var game : targets) {
                if ((igdbAvailable && hasIgdbDetails(game)) || (skipFresh && isSteamFresh(game, now))) {
                    available++;
                    continue;
                }
                try {
                    if (syncSteam(game)) available++; else failed++;
                } catch (RuntimeException error) {
                    failed++;
                    logger.warn("게임 {}의 Steam 상세 정보 갱신 실패 ({})", game.getId(), error.getClass().getSimpleName());
                }
            }
            return new Result(available, failed);
        } finally {
            selected.forEach(runningGames::remove);
        }
    }

    private void syncIgdb(Collection<Long> ids, boolean skipFresh) {
        synchronized (igdbExecution) {
            try {
                igdb.syncTargets(ids, skipFresh);
            } catch (RuntimeException error) {
                String reason = error instanceof ApiException api ? api.code() : error.getClass().getSimpleName();
                logger.warn("IGDB 상세 정보 동기화 중단. Steam 폴백을 계속 진행합니다. ({})", reason);
            }
        }
    }

    private static boolean hasIgdbDetails(Game game) {
        return !game.hasPlaceholderName() && game.getEnglishName() != null
            && game.getMetadataSource() == Game.MetadataSource.IGDB && game.getIgdbSyncStatus() == Game.IgdbSyncStatus.SYNCED
            && game.getIgdbErrorSummary() == null;
    }

    private boolean isSteamFresh(Game game, Instant now) {
        var syncedAt = game.getSteamMetadataSyncedAt();
        return !game.hasPlaceholderName() && syncedAt != null
            && ChronoUnit.HOURS.between(syncedAt, now) < properties.getStaleHours();
    }

    private boolean syncSteam(Game target) {
        var details = (target.getEnglishName() == null ? steam.fetch(target.getSteamAppId())
            : steam.fetchLocalizedDetails(target.getSteamAppId())).orElse(null);
        if (details == null) return false;
        String genres = JsonStringList.writeBounded(json, details.genres(), 200, 500);
        String platforms = JsonStringList.writeBounded(json, details.platforms(), 200, 500);
        String developers = JsonStringList.writeBounded(json, details.developers(), 200, 2000);
        String publishers = JsonStringList.writeBounded(json, details.publishers(), 200, 2000);
        return Boolean.TRUE.equals(write.execute(status -> games.findForUpdate(target.getId()).map(game -> {
            game.syncSteamMetadata(details.localizedName(), details.summary(), details.releaseDate(), genres, platforms,
                details.englishName(), details.headerImageUrl(), details.officialUrl(), developers, publishers, Instant.now());
            return true;
        }).orElse(false)));
    }
}
