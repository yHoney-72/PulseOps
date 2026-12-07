package com.pulseops.brainservice.config;

import com.google.genai.Client;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;

public class GoogleGenAiConfig {

    public Client googleGenAiClient(AiProperties properties,
                                    @Value("${pulseops.ai.api-key:}") String apiKey) {
        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(properties.getConnectTimeout())
                .readTimeout(properties.getResponseTimeout())
                .build();

        HttpOptions.Builder options = HttpOptions.builder()
                .timeout(Math.toIntExact(properties.getResponseTimeout().toMillis()))
                .retryOptions(HttpRetryOptions.builder().attempts(1).build());
        if (properties.getBaseUrl() != null && !properties.getBaseUrl().isBlank()) {
            options.baseUrl(properties.getBaseUrl());
        }
        return Client.builder()
                .apiKey(apiKey)
                .clientOptions(ClientOptions.builder()
                        .customHttpClient(httpClient)
                        .build())
                .httpOptions(options.build())
                .build();
    }
}
