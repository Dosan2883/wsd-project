package com.gamenews.scheduling;

import com.gamenews.common.api.ApiException;
import com.gamenews.ingestion.IngestionRun;
import com.gamenews.ingestion.SteamIngestionService;
import com.gamenews.ingestion.SteamProperties;
import com.gamenews.sync.StartupSyncOrchestrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "ingestion.steam", name = "scheduling-enabled", havingValue = "true", matchIfMissing = true)
public class SteamScheduler {
    private static final Logger logger = LoggerFactory.getLogger(SteamScheduler.class);

    private final SteamIngestionService service;
    private final SteamProperties properties;
    private final StartupSyncOrchestrator orchestrator;

    public SteamScheduler(SteamIngestionService service, SteamProperties properties, StartupSyncOrchestrator orchestrator) {
        this.service = service;
        this.properties = properties;
        this.orchestrator = orchestrator;
    }

    @Scheduled(fixedDelayString = "${ingestion.steam.interval-ms:1800000}", initialDelayString = "${ingestion.steam.initial-delay-ms:1800000}")
    public void collect() {
        if (!properties.isEnabled()) return;
        orchestrator.runScheduled(this::collectNews);
    }

    private void collectNews() {
        try {
            var result = service.collect(IngestionRun.Trigger.SCHEDULED);
            logger.info("Steam 예약 수집 완료: 실행 {}, 상태 {}, 저장 {}, 중복 {}, 실패 {}",
                result.id(), result.status(), result.savedCount(), result.duplicateCount(), result.failedCount());
        } catch (ApiException error) {
            logger.info("Steam 예약 수집 건너뜀: {}", error.code());
        } catch (RuntimeException error) {
            logger.warn("Steam 예약 수집 실행 실패: {}", error.getClass().getSimpleName(), error);
        }
    }
}
