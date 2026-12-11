package com.gamenews.ingestion;

import com.fasterxml.jackson.databind.JsonNode;
import com.gamenews.common.SafeUrls;
import com.gamenews.articles.Article;
import com.gamenews.articles.ArticleStore;
import com.gamenews.articles.Source;
import com.gamenews.games.Game;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Validates and maps Steam's news payload into a stored article. */
@Component
class SteamNewsItemMapper {
    private final SteamContent content;
    private final ArticleStore store;

    SteamNewsItemMapper(SteamContent content, ArticleStore store) {
        this.content = content;
        this.store = store;
    }

    ArticleStore.Stored store(Source source, Game game, JsonNode item) {
        if (!item.isObject() || !"steam_community_announcements".equals(text(item, "feedname"))) throw invalid();
        if (item.has("appid") && (!item.path("appid").canConvertToLong() || item.path("appid").asLong() != game.getSteamAppId())) throw invalid();
        var gid = item.get("gid");
        if (gid == null || !(gid.isTextual() || gid.isIntegralNumber()) || !gid.asText().matches("[0-9]{1,128}")) throw invalid();
        var date = item.get("date");
        if (date == null || !date.isIntegralNumber() || !date.canConvertToLong() || date.asLong() <= 0) throw invalid();
        String url = text(item, "url");
        if (!SafeUrls.steamArticle(url, SafeUrls.MAX_URL_LENGTH)) throw invalid();

        var clean = content.clean(text(item, "contents"));
        return store.store(new ArticleStore.Draft(source.getId(), game.getId(), gid.asText(), content.title(text(item, "title")),
            clean.body(), url, Instant.ofEpochSecond(date.asLong()), clean.excerpt(), clean.thumbnailUrl(), clean.bodyBbcode(),
            clean.bodyBbcode() == null ? Article.BodyFormat.PLAIN : Article.BodyFormat.STEAM_BBCODE));
    }

    private static String text(JsonNode item, String key) {
        var value = item.get(key);
        if (value == null || !value.isTextual()) throw invalid();
        return value.asText();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("필수 항목·게임 번호·출처·원문 주소 형식이 올바르지 않습니다.");
    }
}
