package com.gamenews.games;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.json.JsonStringList;
import com.gamenews.ingestion.SteamContent;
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
        return JsonStringList.read(json, stored);
    }
}
