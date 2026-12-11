package com.gamenews.common.text;

import java.util.Locale;

/** SQL LIKE 검색어의 사용자 입력을 리터럴 부분 문자열로 바꾼다. */
public final class SearchPatterns {
    private SearchPatterns() {}

    public static String contains(String input) {
        String escaped = input.strip().toLowerCase(Locale.ROOT)
            .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }
}
