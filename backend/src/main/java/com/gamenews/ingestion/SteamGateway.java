package com.gamenews.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

@FunctionalInterface
public interface SteamGateway {
    List<JsonNode> fetch(long appId);

    default List<JsonNode> fetch(long appId, int count, Long endDateEpochSeconds) {
        return fetch(appId);
    }

    default List<JsonNode> fetchOnDemand(long appId) { return fetch(appId); }

    default List<JsonNode> fetchArchive(long appId, int count, Long endDateEpochSeconds) {
        return fetch(appId, count, endDateEpochSeconds);
    }
}
