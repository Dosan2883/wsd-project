package com.gamenews.scheduling;

import com.gamenews.common.api.ApiException;
import com.gamenews.pricing.ItadPriceService;
import com.gamenews.pricing.ItadProperties;
import com.gamenews.sync.StartupSyncOrchestrator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "integration.itad", name = "scheduling-enabled", havingValue = "true", matchIfMissing = true)
class ItadPriceScheduler {
    private static final Logger logger = LoggerFactory.getLogger(ItadPriceScheduler.class);

    private final ItadProperties properties;
    private final ItadPriceService service;
    private final StartupSyncOrchestrator orchestrator;

    ItadPriceScheduler(ItadProperties properties, ItadPriceService service, StartupSyncOrchestrator orchestrator) {
        this.properties = properties;
        this.service = service;
        this.orchestrator = orchestrator;
    }

    @Scheduled(fixedDelayString = "${integration.itad.interval-ms:21600000}", initialDelayString = "${integration.itad.initial-delay-ms:21600000}")
    void sync() {
        if (!properties.isAvailable()) return;
        orchestrator.runScheduled(this::syncPrices);
    }

    private void syncPrices() {
        try {
            var result = service.syncAll(null);
            logger.info("ITAD 예약 동기화 완료 (전체 {}, 가격 확인 {}, 판매 없음 {}, 미연동 {}, 실패 {})",
                result.total(), result.available(), result.noListing(), result.unmapped(), result.failed());
        } catch (ApiException error) {
            logger.info("ITAD 예약 동기화 건너뜀 ({})", error.code());
        } catch (RuntimeException error) {
            logger.warn("ITAD 예약 동기화 실행 실패 ({})", error.getClass().getSimpleName(), error);
        }
    }
}
