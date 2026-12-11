package com.gamenews.ingestion;

record SteamNewsPage(int count, Long endDate, boolean interactive) {
    SteamNewsPage(int count, Long endDate) { this(count, endDate, false); }
}
