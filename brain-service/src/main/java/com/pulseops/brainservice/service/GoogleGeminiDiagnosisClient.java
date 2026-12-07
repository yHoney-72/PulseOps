package com.pulseops.brainservice.service;

import com.google.genai.Client;
import com.google.genai.errors.GenAiIOException;
import com.google.genai.types.ListModelsConfig;
import com.google.genai.types.Model;
import com.google.genai.types.GenerateContentConfig;
import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.exception.AiProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.SocketTimeoutException;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GoogleGeminiDiagnosisClient implements DiagnosisAiClient {
    private static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final List<String> FAST_FALLBACK_MODELS = List.of(
            "gemini-3.5-flash-lite",
            "gemini-3.5-flash");
    private static final String PRO_FALLBACK_MODEL = "gemini-3.8-flash";
    private static final Logger log = LoggerFactory.getLogger(GoogleGeminiDiagnosisClient.class);
    private static final Pattern HTTP_STATUS_PATTERN = Pattern.compile(
            "(?i)(?:HTTP(?:/\\d(?:\\.\\d)?)?\\s*|status(?:\\s+code)?\\s*[:=]?\\s*)(\\d{3})");
    private final Client client;
    private final AiProperties properties;
    private final PromptBuilder promptBuilder;
    private final DiagnosisResponseParser parser;

    public GoogleGeminiDiagnosisClient(Client client, AiProperties properties,
                                       PromptBuilder promptBuilder, DiagnosisResponseParser parser) {
        this.client = client;
        this.properties = properties;
        this.promptBuilder = promptBuilder;
        this.parser = parser;
    }

    @Override
    public DiagnosisResponse diagnose(IncidentRequest request) {
        try {
            String primaryModel = properties.getModel() == null || properties.getModel().isBlank()
                    ? DEFAULT_MODEL : properties.getModel();
            String prompt = promptBuilder.build(request);
            log.info("🧠 Using Gemini model: {}", primaryModel);
            return parser.parse(generateWithFallback(primaryModel, prompt));
        } catch (AiProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            logGeminiFailure(ex);
            throw new AiProviderException(classify(ex), "Gemini diagnosis request failed", ex);
        }
    }

    @Override
    public void verifyConnection() {
        try {
            String primaryModel = properties.getModel() == null || properties.getModel().isBlank()
                    ? DEFAULT_MODEL : properties.getModel();
            String response = client.models.generateContent(
                    primaryModel,
                    "Reply with the single word OK.",
                    generationConfig()).text();
            if (response == null || response.isBlank()) {
                throw new AiProviderException(AiProviderException.Kind.INVALID_RESPONSE,
                        "The provider returned no verification content");
            }
        } catch (AiProviderException ex) {
            throw ex;
        } catch (Exception ex) {
            logGeminiFailure(ex);
            throw new AiProviderException(classify(ex), "Gemini verification request failed");
        }
    }

    private GenerateContentConfig generationConfig() {
        return GenerateContentConfig.builder()
                .temperature(properties.getTemperature().floatValue())
                .build();
    }

    private String generateWithFallback(String primaryModel, String prompt) throws Exception {
        Set<String> attemptedModels = new LinkedHashSet<>();
        Exception lastFailure = null;
        Set<String> orderedCandidates = new LinkedHashSet<>();
        orderedCandidates.add(primaryModel);
        orderedCandidates.addAll(FAST_FALLBACK_MODELS);
        orderedCandidates.add(PRO_FALLBACK_MODEL);
        List<String> candidates = new java.util.ArrayList<>(orderedCandidates);

        for (String candidate : candidates) {
            attemptedModels.add(candidate);
            try {
                return client.models.generateContent(candidate, prompt, generationConfig()).text();
            } catch (Exception exception) {
                if (!isFallbackEligible(exception)) {
                    throw exception;
                }
                lastFailure = exception;
                if (candidate.equals(primaryModel) && httpStatus(exception) == 503) {
                    log.warn("⚠️ Gemini primary model busy (503), retrying primary model after 2 seconds...");
                    Thread.sleep(2_000);
                    try {
                        return client.models.generateContent(candidate, prompt, generationConfig()).text();
                    } catch (Exception retryException) {
                        if (!isFallbackEligible(retryException)) {
                            throw retryException;
                        }
                        lastFailure = retryException;
                    }
                }
                int nextIndex = candidates.indexOf(candidate) + 1;
                String nextModel = nextIndex < candidates.size()
                        ? candidates.get(nextIndex) : "discovered flash model";
                if (isIoFailure(lastFailure)) {
                    log.warn("⚠️ Gemini request timed out / IO error on model {}, falling back to {}",
                            candidate, nextModel);
                } else {
                    logFallback(candidate, httpStatus(lastFailure), nextModel);
                }
            }
        }

        String discoveredModel = discoverFlashModel(attemptedModels);
        if (discoveredModel == null) {
            throw lastFailure == null
                    ? new IllegalStateException("No eligible Gemini model was discovered")
                    : lastFailure;
        }
        log.warn("⚠️ Gemini configured candidates unavailable; trying discovered model {}",
                discoveredModel);
        return client.models.generateContent(discoveredModel, prompt, generationConfig()).text();
    }

    private String discoverFlashModel(Set<String> attemptedModels) {
        for (Model model : client.models.list(ListModelsConfig.builder().build())) {
            String name = model.name().orElse("");
            String normalizedName = name.toLowerCase(Locale.ROOT);
            if (normalizedName.contains("flash")
                    && !normalizedName.contains("tts")
                    && !normalizedName.contains("image")
                    && !normalizedName.contains("audio")
                    && !attemptedModels.contains(name)
                    && !attemptedModels.contains(stripModelsPrefix(name))) {
                return name;
            }
        }
        return null;
    }

    private String stripModelsPrefix(String modelName) {
        return modelName.startsWith("models/") ? modelName.substring("models/".length()) : modelName;
    }

    private void logFallback(String model, int status, String nextModel) {
        log.warn("⚠️ Gemini model {} returned HTTP {}; continuing with {}",
                model, status, nextModel);
    }

    private boolean isFallbackEligible(Throwable exception) {
        int status = httpStatus(exception);
        return status == 404 || status == 503 || status == 429 || isIoFailure(exception);
    }

    private boolean isIoFailure(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof GenAiIOException
                    || cause instanceof IOException
                    || cause instanceof SocketTimeoutException) {
                return true;
            }
            String message = cause.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("timeout")) {
                return true;
            }
        }
        return false;
    }

    private int httpStatus(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            String reflectedStatus = invokeStringAccessor(
                    cause, "statusCode", "getStatusCode", "code");
            if (reflectedStatus != null) {
                Matcher reflectedMatcher = Pattern.compile("\\b(\\d{3})\\b")
                        .matcher(reflectedStatus);
                if (reflectedMatcher.find()) {
                    return Integer.parseInt(reflectedMatcher.group(1));
                }
            }
            Matcher statusMatcher = HTTP_STATUS_PATTERN.matcher(
                    cause.getMessage() == null ? "" : cause.getMessage());
            if (statusMatcher.find()) {
                return Integer.parseInt(statusMatcher.group(1));
            }
        }
        return -1;
    }

    private void logGeminiFailure(Exception exception) {
        String status = "unavailable";
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            Matcher statusMatcher = HTTP_STATUS_PATTERN.matcher(
                    cause.getMessage() == null ? "" : cause.getMessage());
            if (statusMatcher.find()) {
                status = statusMatcher.group(1);
            }
            String reflectedStatus = invokeStringAccessor(cause, "statusCode", "getStatusCode", "code");
            if (reflectedStatus != null) {
                status = reflectedStatus;
            }
        }
        log.error("Gemini API request failed: HTTP status={}, failure type={}",
                status, exception.getClass().getSimpleName());
    }

    private String invokeStringAccessor(Throwable exception, String... accessorNames) {
        for (String accessorName : accessorNames) {
            try {
                Method accessor = exception.getClass().getMethod(accessorName);
                Object value = accessor.invoke(exception);
                if (value != null) {
                    return String.valueOf(value);
                }
            } catch (ReflectiveOperationException ignored) {
                // SDK exception types vary; the original exception remains logged below.
            }
        }
        return null;
    }

    private AiProviderException.Kind classify(Exception ex) {
        for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage() == null ? "" : cause.getMessage().toLowerCase();
            if (cause instanceof SocketTimeoutException || message.contains("timeout")) {
                return AiProviderException.Kind.TIMEOUT;
            }
            if (message.contains("401") || message.contains("403") || message.contains("api key")) {
                return AiProviderException.Kind.AUTHENTICATION;
            }
            if (message.contains("429") || message.contains("rate")) {
                return AiProviderException.Kind.RATE_LIMIT;
            }
        }
        return AiProviderException.Kind.CONNECTION;
    }
}
