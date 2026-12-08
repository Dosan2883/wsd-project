package com.gamenews.sync;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SyncStatusController {
    private final StartupSyncOrchestrator orchestrator;

    public SyncStatusController(StartupSyncOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @GetMapping("/api/system/sync-status")
    StatusView status() {
        return StatusView.from(orchestrator.status());
    }

    @PostMapping("/api/admin/sync/full")
    @ResponseStatus(HttpStatus.ACCEPTED)
    StatusView runFull() {
        return StatusView.from(orchestrator.runFullPipeline(StartupSyncOrchestrator.Trigger.MANUAL));
    }

    record StatusView(String status, long newsCount, long newsTargetCount) {
        static StatusView from(StartupSyncOrchestrator.Snapshot snapshot) {
            return new StatusView(snapshot.status().name(), snapshot.newsCount(), snapshot.newsTargetCount());
        }
    }
}
