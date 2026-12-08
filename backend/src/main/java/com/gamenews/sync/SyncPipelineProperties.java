package com.gamenews.sync;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("sync.pipeline")
public record SyncPipelineProperties(
    @DefaultValue("true") boolean startupEnabled,
    @DefaultValue("500") @Min(10) @Max(2000) int startupNewsTargetCount,
    @DefaultValue("50") @Min(5) @Max(200) int catalogTargetGames,
    @DefaultValue("true") boolean includeGameDetails,
    @DefaultValue("true") boolean includePrices
) {}
