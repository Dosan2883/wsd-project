package com.gamenews.common.http;

import com.gamenews.common.Limits;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ExternalHttpConfiguration {
    @Bean(destroyMethod = "close")
    HttpClient externalHttpClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Bean
    ExternalHttpSupport externalHttpSupport(HttpClient externalHttpClient) {
        return new ExternalHttpSupport(externalHttpClient, 10000, 2, Limits.MAX_EXTERNAL_RESPONSE_BYTES);
    }
}
