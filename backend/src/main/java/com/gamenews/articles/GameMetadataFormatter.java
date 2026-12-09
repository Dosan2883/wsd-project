package com.gamenews.articles;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.ingestion.SteamContent;
import java.util.ArrayList;
import java.util.List;

/** 게임 메타데이터에서 화면용 커버 URL과 저장된 이름 목록을 일관되게 만든다. */
public final class GameMetadataFormatter {
    private GameMetadataFormatter() {}

    public static String coverUrl(String coverImageId, String steamHeaderImageUrl) {
        String id = validCoverImageId(coverImageId);
        return id == null ? SteamContent.safeImage(steamHeaderImageUrl)
            : "https://images.igdb.com/igdb/image/upload/t_cover_big/" + id + ".jpg";
    }

    public static String validCoverImageId(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{1,120}") ? value : null;
    }

    public static List<String> names(ObjectMapper json, String stored) {
        if (stored == null) return List.of();
        try {
            var node = json.readTree(stored);
            if (node == null || !node.isArray()) return List.of();
            var result = new ArrayList<String>();
            for (var item : node) {
                if (item.isTextual() && !item.asText().isBlank()) result.add(item.asText());
            }
            return List.copyOf(result);
        } catch (java.io.IOException ignored) {
            return List.of();
        }
    }
}
