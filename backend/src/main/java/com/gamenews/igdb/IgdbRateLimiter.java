package com.gamenews.igdb;

import com.gamenews.ingestion.ExternalHttpSupport;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class IgdbRateLimiter {
    private final Semaphore requests = new Semaphore(2, true);
    private final long intervalNanos;
    private final Object starts = new Object();
    private long lastStart;

    public IgdbRateLimiter(IgdbProperties properties) { intervalNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(280, properties.getMinIntervalMs())); }
    public ExternalHttpSupport.Permit acquire() throws InterruptedException {
        requests.acquire();
        boolean granted = false;
        try {
            synchronized (starts) {
                long remaining;
                while (lastStart != 0 && (remaining = intervalNanos - (System.nanoTime() - lastStart)) > 0) {
                    TimeUnit.NANOSECONDS.sleep(remaining);
                }
                lastStart = System.nanoTime();
            }
            granted = true;
            return requests::release;
        } finally { if (!granted) requests.release(); }
    }
}
