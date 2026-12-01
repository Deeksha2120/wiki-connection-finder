package com.example.wikiconnectionfinder.config;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class GeminiClientConfig {

    @Bean
    RestClient geminiRestClient(RestClient.Builder builder,
            @Value("${gemini.connect-timeout:3s}") Duration connectTimeout,
            @Value("${gemini.read-timeout:15s}") Duration readTimeout) {
        return buildClient(builder, connectTimeout, readTimeout);
    }

    @Bean
    RestClient geminiExplanationRestClient(RestClient.Builder builder,
            @Value("${gemini.connect-timeout:3s}") Duration connectTimeout,
            @Value("${gemini.explanation-read-timeout:40s}") Duration readTimeout) {
        return buildClient(builder, connectTimeout, readTimeout);
    }

    private RestClient buildClient(RestClient.Builder builder, Duration connectTimeout, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return builder.baseUrl("https://generativelanguage.googleapis.com/v1beta")
                .requestFactory(requestFactory)
                .build();
    }
}
