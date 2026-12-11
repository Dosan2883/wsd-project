package com.gamenews.common.concurrent;

import com.gamenews.common.http.ExternalHttpSupport;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Limits request start frequency and optionally keeps a concurrency slot for the response lifetime. */
public final class MinIntervalRateLimiter {
    private final Semaphore requests;
    private final long intervalNanos;
    private final boolean holdPermitUntilResponse;
    private final Object starts = new Object();
    private long lastStart;

    public MinIntervalRateLimiter(int maxConcurrent, long minIntervalMs, boolean holdPermitUntilResponse) {
        if (maxConcurrent < 1 || minIntervalMs < 0) throw new IllegalArgumentException("Rate limit settings are invalid.");
        this.requests = new Semaphore(maxConcurrent, true);
        this.intervalNanos = TimeUnit.MILLISECONDS.toNanos(minIntervalMs);
        this.holdPermitUntilResponse = holdPermitUntilResponse;
    }

    public ExternalHttpSupport.Permit acquire() throws InterruptedException {
        requests.acquire();
        boolean transferred = false;
        try {
            synchronized (starts) {
                long remaining;
                while (lastStart != 0 && (remaining = intervalNanos - (System.nanoTime() - lastStart)) > 0) {
                    TimeUnit.NANOSECONDS.sleep(remaining);
                }
                lastStart = System.nanoTime();
            }
            if (holdPermitUntilResponse) {
                transferred = true;
                return requests::release;
            }
            requests.release();
            transferred = true;
            return () -> {};
        } finally {
            if (!transferred) requests.release();
        }
    }
}
