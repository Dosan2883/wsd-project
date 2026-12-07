package com.gamenews.igdb;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("integration.igdb")
public class IgdbProperties {
    private boolean enabled;
    private String clientId = "";
    private String clientSecret = "";
    @Min(100) @Max(30000) private int timeoutMs = 10000;
    @Min(0) @Max(2) private int maxRetries = 2;
    @Min(280) private long minIntervalMs = 280;
    @Min(1) private long staleHours = 168;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean value) { enabled = value; }
    public String getClientId() { return clientId; }
    public void setClientId(String value) { clientId = value; }
    public String getClientSecret() { return clientSecret; }
    public void setClientSecret(String value) { clientSecret = value; }
    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int value) { timeoutMs = value; }
    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int value) { maxRetries = value; }
    public long getMinIntervalMs() { return minIntervalMs; }
    public void setMinIntervalMs(long value) { minIntervalMs = value; }
    public long getStaleHours() { return staleHours; }
    public void setStaleHours(long value) { staleHours = value; }
    public boolean available() {
        return enabled && clientId != null && clientId.matches("[A-Za-z0-9_-]{1,200}")
            && clientSecret != null && !clientSecret.isBlank();
    }
}
