package com.gamenews.pricing;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ItadProperties.class)
public class ItadConfiguration {
    @Bean(defaultCandidate = false, destroyMethod = "close")
    ExecutorService itadRefreshExecutor() { return Executors.newVirtualThreadPerTaskExecutor(); }
}
