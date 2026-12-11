package com.gamenews.ingestion;

import com.gamenews.articles.Source;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Starts a best-effort collection when a user opens an uncached game's news. */
@Service
class SteamOnDemandService {
    private static final Logger logger = LoggerFactory.getLogger(SteamOnDemandService.class);

    private final SteamProperties properties;
    private final SteamCatalog catalog;
    private final SteamAppCollector collector;

    SteamOnDemandService(SteamProperties properties, SteamCatalog catalog, SteamAppCollector collector) {
        this.properties = properties;
        this.catalog = catalog;
        this.collector = collector;
    }

    void collectForApp(long appId) {
        if (!properties.isEnabled()) return;
        try {
            Source source = catalog.source();
            if (source.isActive()) collector.collect(source, appId, null, true, null, () -> {});
        } catch (RuntimeException error) {
            logger.warn("AppID {} 즉시 수집 준비 실패: {}", appId, error.getClass().getSimpleName(), error);
        }
    }
}
