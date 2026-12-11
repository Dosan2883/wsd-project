package com.gamenews.ingestion;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class SteamIngestionHistoryService {
    private final IngestionRunRepository runs;
    private final SteamProperties properties;

    SteamIngestionHistoryService(IngestionRunRepository runs, SteamProperties properties) {
        this.runs = runs;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    SteamIngestionService.RunPage history(int page, int size) {
        var result = runs.findAll(PageRequest.of(page, size, Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id"))));
        return new SteamIngestionService.RunPage(result.stream().map(SteamIngestionService.RunView::from).toList(), page, size,
            result.getTotalElements(), result.getTotalPages(), properties.isEnabled(),
            properties.isEnabled() && properties.isSchedulingEnabled(), properties.getIntervalMs());
    }
}
