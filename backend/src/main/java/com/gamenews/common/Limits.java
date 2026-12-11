package com.gamenews.common;

public final class Limits {
    public static final long MAX_STEAM_APP_ID = 4_294_967_295L;
    public static final int MAX_EXTERNAL_RESPONSE_BYTES = 4 * 1024 * 1024;
    public static final long SYNC_LEASE_SECONDS = 600L;

    private Limits() {}
}
