package com.gamenews.scheduling;

import com.gamenews.games.GameRepository;
import com.gamenews.games.GameMetadataEnrichmentService;
import com.gamenews.sync.StartupSyncOrchestrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "sync.pipeline", name = "include-game-details", havingValue = "true", matchIfMissing = true)
class GameMetadataScheduler {
    private static final Logger logger = LoggerFactory.getLogger(GameMetadataScheduler.class);

    private final GameRepository games;
    private final GameMetadataEnrichmentService metadata;
    private final StartupSyncOrchestrator orchestrator;

    GameMetadataScheduler(GameRepository games, GameMetadataEnrichmentService metadata, StartupSyncOrchestrator orchestrator) {
        this.games = games;
        this.metadata = metadata;
        this.orchestrator = orchestrator;
    }

    @Scheduled(initialDelayString = "${sync.pipeline.game-details.initial-delay-ms:43200000}",
        fixedDelayString = "${sync.pipeline.game-details.interval-ms:43200000}")
    void refresh() {
        try {
            orchestrator.runScheduled(() -> {
                var result = metadata.syncTargets(games.findRegisteredIds(), true);
                logger.info("게임 상세 예약 동기화 완료 (정보 확인 {}, 실패 {})", result.available(), result.failed());
            });
        } catch (RuntimeException error) {
            logger.warn("게임 상세 예약 동기화 실행 실패 ({})", error.getClass().getSimpleName(), error);
        }
    }
}
