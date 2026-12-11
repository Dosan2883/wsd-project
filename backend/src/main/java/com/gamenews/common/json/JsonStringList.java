package com.gamenews.common.json;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamenews.common.text.TextExcerpt;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Reads and writes bounded JSON arrays of strings stored in domain columns. */
public final class JsonStringList {
    private JsonStringList() {}

    public static List<String> read(ObjectMapper json, String stored) {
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

    public static String write(ObjectMapper json, List<String> values) {
        try { return json.writeValueAsString(values == null ? List.of() : values); }
        catch (JsonProcessingException error) { throw new IllegalArgumentException("목록을 저장할 수 없습니다."); }
    }

    public static String writeBounded(ObjectMapper json, List<String> values, int valueLimit, int jsonLimit) {
        var kept = new LinkedHashSet<String>();
        if (values != null) for (String value : values) {
            String clean = value == null || value.isBlank() ? null : TextExcerpt.limit(value.strip(), valueLimit);
            if (clean == null || !kept.add(clean)) continue;
            if (write(json, List.copyOf(kept)).length() > jsonLimit) {
                kept.remove(clean);
                break;
            }
        }
        return write(json, List.copyOf(kept));
    }
}
