package com.gamenews.sync;

import com.gamenews.common.api.ApiException;
import com.gamenews.games.GameMetadataEnrichmentService;
import com.gamenews.ingestion.SteamGameRegistered;
import com.gamenews.pricing.ItadPriceService;
import com.gamenews.pricing.ItadProperties;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class OnDemandGameEnrichment {
    private static final Logger logger = LoggerFactory.getLogger(OnDemandGameEnrichment.class);

    private final Executor executor;
    private final SyncPipelineProperties properties;
    private final GameMetadataEnrichmentService metadata;
    private final ItadPriceService prices;
    private final ItadProperties priceProperties;
    private final Set<Long> pending = ConcurrentHashMap.newKeySet();

    OnDemandGameEnrichment(@Qualifier("onDemandTaskExecutor") Executor executor, SyncPipelineProperties properties,
                           GameMetadataEnrichmentService metadata, ItadPriceService prices, ItadProperties priceProperties) {
        this.executor = executor;
        this.properties = properties;
        this.metadata = metadata;
        this.prices = prices;
        this.priceProperties = priceProperties;
    }

    @TransactionalEventListener(fallbackExecution = true)
    void onGameRegistered(SteamGameRegistered event) {
        long gameId = event.gameId();
        boolean includeDetails = properties.includeGameDetails();
        boolean includePrice = properties.includePrices() && priceProperties.isAvailable();
        if ((!includeDetails && !includePrice) || !pending.add(gameId)) return;
        try {
            executor.execute(() -> {
                try {
                    if (includeDetails) run(gameId, "상세", () -> metadata.syncTargets(List.of(gameId), true));
                    if (includePrice) run(gameId, "가격", () -> prices.syncOne(gameId, null));
                } finally {
                    pending.remove(gameId);
                }
            });
        } catch (RejectedExecutionException error) {
            pending.remove(gameId);
            logger.warn("신규 게임 {}의 후속 동기화를 예약하지 못했습니다.", gameId);
        }
    }

    private static void run(long gameId, String stage, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException error) {
            String reason = error instanceof ApiException api ? api.code() : error.getClass().getSimpleName();
            logger.warn("신규 게임 {}의 {} 동기화 중단 ({})", gameId, stage, reason);
        }
    }
}
