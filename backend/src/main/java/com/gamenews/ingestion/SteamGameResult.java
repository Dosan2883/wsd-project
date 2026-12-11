package com.gamenews.ingestion;

import java.util.ArrayList;
import java.util.List;

final class SteamGameResult {
    int fetched;
    int saved;
    int duplicates;
    int failed;
    Long gameId;
    Long nextEndDate;
    boolean createdGame;
    boolean pageFailed;
    final List<String> errors = new ArrayList<>();

    void fail(String message) {
        failed++;
        note(message);
    }

    void note(String message) {
        if (errors.size() < 12) errors.add(message);
    }

    void add(SteamGameResult other) {
        fetched += other.fetched;
        saved += other.saved;
        duplicates += other.duplicates;
        failed += other.failed;
        errors.addAll(other.errors.subList(0, Math.min(12 - errors.size(), other.errors.size())));
    }
}
