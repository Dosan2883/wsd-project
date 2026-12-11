package com.gamenews.ingestion;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import org.springframework.stereotype.Service;

/** Stable application facade for Steam batch, archive, history, and on-demand use cases. */
@Service
public class SteamIngestionService {
    public record RunView(Long id, String source, IngestionRun.Trigger trigger, IngestionRun.Status status,
                          Instant startedAt, Instant finishedAt, int fetchedCount, int savedCount,
                          int duplicateCount, int failedCount, String errorSummary) {
        static RunView from(IngestionRun run) {
            return new RunView(run.getId(), run.getSource().getName(), run.getTrigger(), run.getStatus(), run.getStartedAt(),
                run.getFinishedAt(), run.getFetchedCount(), run.getSavedCount(), run.getDuplicateCount(), run.getFailedCount(), run.getErrorSummary());
        }
    }
    public record RunPage(List<RunView> items, int page, int size, long totalElements, int totalPages,
                          boolean enabled, boolean schedulingEnabled, long intervalMs) {}
    public record TargetResult(RunView run, Set<Long> collectedGameIds, long publishedCount) {}
    public record ArchiveResult(long gameId, int fetchedCount, int savedCount, int duplicateCount,
                                boolean exhausted, long totalPublishedCount) {}

    private final SteamBatchIngestionService batches;
    private final SteamArchiveService archives;
    private final SteamOnDemandService onDemand;
    private final SteamIngestionHistoryService history;

    SteamIngestionService(SteamBatchIngestionService batches, SteamArchiveService archives,
                          SteamOnDemandService onDemand, SteamIngestionHistoryService history) {
        this.batches = batches;
        this.archives = archives;
        this.onDemand = onDemand;
        this.history = history;
    }

    public RunView collect(IngestionRun.Trigger trigger) {
        return batches.collect(trigger);
    }

    public RunView collect(IngestionRun.Trigger trigger, IntConsumer onSavedCount) {
        return batches.collect(trigger, onSavedCount);
    }

    public TargetResult collectUpTo(IngestionRun.Trigger trigger, int targetNewsCount) {
        return batches.collectUpTo(trigger, targetNewsCount);
    }

    public TargetResult collectUpTo(IngestionRun.Trigger trigger, int targetNewsCount, LongConsumer onPublishedCount) {
        return batches.collectUpTo(trigger, targetNewsCount, onPublishedCount);
    }

    public boolean isArchiveEnabled() {
        return archives.isEnabled();
    }

    public ArchiveResult collectOlderForGame(long gameId, int count) {
        return archives.collectOlderForGame(gameId, count);
    }

    public void collectForApp(long appId) {
        onDemand.collectForApp(appId);
    }

    public RunPage history(int page, int size) {
        return history.history(page, size);
    }
}
