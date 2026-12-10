package com.gamenews.pricing;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("integration.itad")
public class ItadProperties {
    private static final List<String> SUPPORTED_COUNTRIES = List.of("KR", "US", "JP", "GB", "DE", "CA", "AU");
    private static final Map<String, String> CURRENCIES = Map.of(
        "KR", "KRW", "US", "USD", "JP", "JPY", "GB", "GBP", "DE", "EUR", "CA", "CAD", "AU", "AUD");

    private boolean enabled;
    private String apiKey = "";
    private String defaultCountry = "KR";
    private List<String> allowedCountries = SUPPORTED_COUNTRIES;
    @Min(100) @Max(10000) private int timeoutMs = 10000;
    @Min(0) @Max(2) private int maxRetries = 2;
    @Min(1) private long cacheTtlMinutes = 360;
    @Min(1) private long maxStaleHours = 72;
    private boolean schedulingEnabled = true;
    @Min(1000) private long intervalMs = 21600000;
    @Min(0) private long initialDelayMs = 21600000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean value) { enabled = value; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String value) { apiKey = value == null ? "" : value.strip(); }
    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int value) { timeoutMs = value; }
    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int value) { maxRetries = value; }
    public long getCacheTtlMinutes() { return cacheTtlMinutes; }
    public void setCacheTtlMinutes(long value) { cacheTtlMinutes = value; }
    public long getMaxStaleHours() { return maxStaleHours; }
    public void setMaxStaleHours(long value) { maxStaleHours = value; }
    public boolean isSchedulingEnabled() { return schedulingEnabled; }
    public void setSchedulingEnabled(boolean value) { schedulingEnabled = value; }
    public long getIntervalMs() { return intervalMs; }
    public void setIntervalMs(long value) { intervalMs = value; }
    public long getInitialDelayMs() { return initialDelayMs; }
    public void setInitialDelayMs(long value) { initialDelayMs = value; }

    public String getDefaultCountry() {
        return allowedCountries.contains(defaultCountry) ? defaultCountry : allowedCountries.getFirst();
    }

    public void setDefaultCountry(String value) {
        defaultCountry = value == null ? "KR" : value.strip().toUpperCase(Locale.ROOT);
    }

    public List<String> getAllowedCountries() { return allowedCountries; }

    String currencyFor(String country) { return CURRENCIES.get(country); }

    public void setAllowedCountries(List<String> values) {
        var supported = (values == null ? SUPPORTED_COUNTRIES : values).stream().filter(Objects::nonNull)
            .map(value -> value.strip().toUpperCase(Locale.ROOT))
            .filter(SUPPORTED_COUNTRIES::contains).distinct().toList();
        allowedCountries = supported.isEmpty() ? SUPPORTED_COUNTRIES : supported;
    }

    public boolean isAvailable() {
        return enabled && !apiKey.isBlank() && apiKey.chars().allMatch(character -> character >= 33 && character <= 126);
    }
}
