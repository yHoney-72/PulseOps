package com.pulseops.brainservice.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.exception.AiProviderException;
import com.pulseops.brainservice.service.DiagnosisAiClient;
import com.pulseops.brainservice.service.DiagnosisResponseParser;
import com.pulseops.brainservice.service.GoogleGeminiDiagnosisClient;
import com.pulseops.brainservice.service.OpenAiCompatibleDiagnosisClient;
import com.pulseops.brainservice.service.PromptBuilder;
import com.pulseops.brainservice.service.ReloadableDiagnosisAiClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({AiProperties.class, McpProperties.class})
public class AiConfiguration {

    @Bean
    ReloadableDiagnosisAiClient diagnosisAiClient(
            AiProperties properties,
            ObjectMapper objectMapper,
            DiagnosisResponseParser parser,
            PromptBuilder promptBuilder) {
        return new ReloadableDiagnosisAiClient(() ->
                createDiagnosisClient(properties, objectMapper, parser, promptBuilder));
    }

    private DiagnosisAiClient createDiagnosisClient(
            AiProperties properties,
            ObjectMapper objectMapper,
            DiagnosisResponseParser parser,
            PromptBuilder promptBuilder) {
        if (!properties.isEnabled()) {
            return request -> {
                throw new AiProviderException(AiProviderException.Kind.DISABLED,
                        "AI diagnosis is disabled");
            };
        }
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            return request -> {
                throw new AiProviderException(AiProviderException.Kind.AUTHENTICATION,
                        "Configured AI provider API key is missing");
            };
        }
        return switch (properties.getProvider().trim().toLowerCase(java.util.Locale.ROOT)) {
            case "google-gemini" -> new GoogleGeminiDiagnosisClient(
                    new GoogleGenAiConfig().googleGenAiClient(properties, properties.getApiKey()),
                    properties, promptBuilder, parser);
            case "openai-compatible" -> new OpenAiCompatibleDiagnosisClient(
                    createRestClient(properties), properties, promptBuilder, objectMapper, parser);
            default -> throw new AiProviderException(AiProviderException.Kind.UNSUPPORTED,
                    "Configured AI provider is not supported");
        };
    }

    private RestClient createRestClient(AiProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
        var requestFactory = new org.springframework.http.client.JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.getResponseTimeout());
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
