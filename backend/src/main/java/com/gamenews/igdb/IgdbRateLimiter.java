package com.gamenews.igdb;

import com.gamenews.common.concurrent.MinIntervalRateLimiter;
import com.gamenews.common.http.ExternalHttpSupport;
import org.springframework.stereotype.Component;

@Component
public class IgdbRateLimiter {
    private final MinIntervalRateLimiter limiter;

    public IgdbRateLimiter(IgdbProperties properties) {
        limiter = new MinIntervalRateLimiter(2, Math.max(280, properties.getMinIntervalMs()), true);
    }

    public ExternalHttpSupport.Permit acquire() throws InterruptedException {
        return limiter.acquire();
    }
}
