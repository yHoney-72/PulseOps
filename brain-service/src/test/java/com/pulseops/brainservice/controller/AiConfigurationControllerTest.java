package com.pulseops.brainservice.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.exception.AiProviderException;
import com.pulseops.brainservice.service.DiagnosisAiClient;
import com.pulseops.brainservice.service.AiRuntimeSettingsService;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AiConfigurationControllerTest {

    private final AiProperties properties = new AiProperties();
    private final DiagnosisAiClient diagnosisAiClient = mock(DiagnosisAiClient.class);
    private final AiRuntimeSettingsService settingsService = mock(AiRuntimeSettingsService.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        properties.setEnabled(true);
        properties.setProvider("openai-compatible");
        properties.setModel("local-model");
        properties.setBaseUrl("https://provider.example/v1");
        properties.setApiKey("provider-secret");
        properties.setTemperature(0.25);
        AiConfigurationController controller =
                new AiConfigurationController(properties, diagnosisAiClient, settingsService);
        ReflectionTestUtils.setField(controller, "apiKey", "pulseops-shared-secret");
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void returnsNonSecretConfigurationForAuthorizedDashboard() throws Exception {
        mockMvc.perform(get("/api/v1/ai/configuration")
                        .header("X-PulseOps-Operator-Key", "pulseops-shared-secret"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.provider").value("openai-compatible"))
                .andExpect(jsonPath("$.model").value("local-model"))
                .andExpect(jsonPath("$.apiKeyConfigured").value(true))
                .andExpect(jsonPath("$.customEndpointConfigured").value(true))
                .andExpect(jsonPath("$.temperature").value(0.25))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("provider-secret"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("provider.example"))));
    }

    @Test
    void requiresSharedKeyForConfigurationAndVerification() throws Exception {
        mockMvc.perform(get("/api/v1/ai/configuration"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/ai/configuration/verify")
                        .header("X-PulseOps-Operator-Key", "wrong-key"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(diagnosisAiClient);
    }

    @Test
    void acceptsOidcAdminSessionForConfigurationSaveAndVerification() throws Exception {
        var admin = new UsernamePasswordAuthenticationToken(
                "pulseops-admin", "N/A",
                java.util.List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));

        mockMvc.perform(get("/api/v1/ai/configuration").principal(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                        "/api/v1/ai/configuration")
                        .principal(admin)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "enabled": true,
                                  "provider": "google-gemini",
                                  "model": "gemini-3.8-flash",
                                  "temperature": 0.1,
                                  "connectTimeoutMs": 3000,
                                  "responseTimeoutMs": 10000
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));
        verify(settingsService).update(org.mockito.ArgumentMatchers.any());

        mockMvc.perform(post("/api/v1/ai/configuration/verify").principal(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verify(diagnosisAiClient).verifyConnection();
    }

    @Test
    void oidcViewerCanReadButCannotVerifyOrUpdateAiConfiguration() throws Exception {
        var viewer = new UsernamePasswordAuthenticationToken(
                "pulseops-viewer", "N/A",
                java.util.List.of(new SimpleGrantedAuthority("ROLE_VIEWER")));

        mockMvc.perform(get("/api/v1/ai/configuration").principal(viewer))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/ai/configuration/verify").principal(viewer))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                        "/api/v1/ai/configuration")
                        .principal(viewer)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "enabled": true,
                                  "provider": "google-gemini",
                                  "model": "gemini-3.8-flash",
                                  "temperature": 0.1,
                                  "connectTimeoutMs": 3000,
                                  "responseTimeoutMs": 10000
                                }
                                """))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(settingsService, diagnosisAiClient);
    }

    @Test
    void verifiesProviderAndReportsOnlySanitizedFailures() throws Exception {
        mockMvc.perform(post("/api/v1/ai/configuration/verify")
                        .header("X-PulseOps-Operator-Key", "pulseops-shared-secret"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.model").value("local-model"));
        verify(diagnosisAiClient).verifyConnection();

        reset(diagnosisAiClient);
        doThrow(new AiProviderException(AiProviderException.Kind.AUTHENTICATION,
                "provider error included provider-secret"))
                .when(diagnosisAiClient).verifyConnection();
        mockMvc.perform(post("/api/v1/ai/configuration/verify")
                        .header("X-PulseOps-Operator-Key", "pulseops-shared-secret"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION"))
                .andExpect(jsonPath("$.message").value(
                        "The provider rejected the configured credentials."))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("provider-secret"))));
    }

    @Test
    void reportsDisabledVerificationAsConflict() throws Exception {
        properties.setEnabled(false);
        doThrow(new AiProviderException(AiProviderException.Kind.DISABLED,
                "AI diagnosis is disabled"))
                .when(diagnosisAiClient).verifyConnection();

        mockMvc.perform(post("/api/v1/ai/configuration/verify")
                        .header("X-PulseOps-Operator-Key", "pulseops-shared-secret"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("DISABLED"));
    }
}
