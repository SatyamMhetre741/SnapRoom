package com.snaproom.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AsyncConfig {

    @Value("${ai.service.url}")
    private String aiServiceUrl;

    @Bean(name = "photoTaskExecutor")
    public Executor photoTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("PhotoWorker-");
        executor.initialize();
        return executor;
    }

    @Bean
    public RestClient restClient() {
        if (aiServiceUrl == null || aiServiceUrl.isBlank()) {
            throw new IllegalStateException("AI_SERVICE_URL environment variable must be set.");
        }
        // Uvicorn serves the internal AI endpoint over HTTP/1.1. Explicitly
        // use the URLConnection-based request factory so the JDK client does
        // not attempt an h2c upgrade, which Uvicorn logs as an unsupported
        // upgrade and can leave multipart requests unparsed.
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(90));

        return RestClient.builder()
                .baseUrl(aiServiceUrl)
                .requestFactory(requestFactory)
                .build();
    }
}
