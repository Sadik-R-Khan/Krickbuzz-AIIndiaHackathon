package com.krikbuzz.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class GeminiConfig {

    @Bean(name = "geminiRestClient")
    public RestClient geminiRestClient(AppProperties properties) {
        AppProperties.Gemini cfg = properties.gemini();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(cfg.connectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(cfg.readTimeoutMs()));

        return RestClient.builder()
                .baseUrl(cfg.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    @Bean(name = "ttsRestClient")
    public RestClient ttsRestClient(
            AppProperties properties,
            @Value("${app.tts.timeout-ms:4500}") int timeoutMs
    ) {
        AppProperties.Gemini cfg = properties.gemini();
        int safeTimeout = Math.max(500, timeoutMs);
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(3000, safeTimeout)))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(safeTimeout));

        return RestClient.builder()
                .baseUrl(cfg.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }

    @Bean(name = "sarvamRestClient")
    public RestClient sarvamRestClient(
            @Value("${app.tts.sarvam-base-url:https://api.sarvam.ai}") String sarvamBaseUrl,
            @Value("${app.tts.timeout-ms:4500}") int timeoutMs
    ) {
        int safeTimeout = Math.max(500, timeoutMs);
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(3000, safeTimeout)))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(safeTimeout));

        return RestClient.builder()
                .baseUrl(sarvamBaseUrl)
                .requestFactory(requestFactory)
                .build();
    }
}
