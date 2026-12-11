package com.gamenews.common;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/** 외부에서 온 링크를 용도별 허용 규칙으로 검증한다. */
public final class SafeUrls {
    public static final int MAX_URL_LENGTH = 2048;

    private static final Set<String> STEAM_ARTICLE_HOSTS = Set.of(
        "store.steampowered.com", "steamcommunity.com", "www.steamcommunity.com", "steamstore-a.akamaihd.net");

    private SafeUrls() {}

    public static String https(String value, int maxLength) {
        return validated(value, maxLength, Set.of("https"), Set.of(-1, 443));
    }

    public static String httpOrHttps(String value, int maxLength) {
        return validated(value, maxLength, Set.of("http", "https"), Set.of(-1, 80, 443));
    }

    public static boolean steamArticle(String value, int maxLength) {
        String safe = https(value, maxLength);
        if (safe == null) return false;
        String host = URI.create(safe).getHost().toLowerCase(Locale.ROOT);
        return STEAM_ARTICLE_HOSTS.contains(host);
    }

    private static String validated(String value, int maxLength, Set<String> schemes, Set<Integer> ports) {
        if (value == null || value.length() > maxLength) return null;
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if (scheme == null || !schemes.contains(scheme.toLowerCase(Locale.ROOT)) || uri.getHost() == null
                || uri.getRawUserInfo() != null || !ports.contains(uri.getPort())) return null;
            String safe = uri.toASCIIString();
            return safe.length() <= maxLength ? safe : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
