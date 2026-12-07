package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.IncidentRequest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DiagnosisServiceTest {

    @Test
    void diagnoseReturnsStructuredDiagnosis() {
        DiagnosisAiClient client = mock(DiagnosisAiClient.class);
        DiagnosisResponse expected = new DiagnosisResponse();
        expected.setRootCause("Database connection pool exhaustion");
        expected.setEvidence("Connection pool exhausted after 30 seconds");
        expected.setConfidence(0.9);
        expected.setRecommendedNextSteps(List.of("Check database connections"));
        when(client.diagnose(any())).thenReturn(expected);

        DiagnosisService service = new DiagnosisService(client);
        IncidentRequest request = request();

        DiagnosisResponse actual = service.diagnose(request);

        assertEquals(expected.getRootCause(), actual.getRootCause());
        assertEquals(expected.getEvidence(), actual.getEvidence());
        assertEquals(0.9, actual.getConfidence(), 0.001);
        assertEquals(expected.getRecommendedNextSteps(), actual.getRecommendedNextSteps());
        verify(client).diagnose(request);
    }

    @Test
    void diagnosePropagatesProviderException() {
        DiagnosisAiClient client = mock(DiagnosisAiClient.class);
        when(client.diagnose(any())).thenThrow(new RuntimeException("AI service unavailable"));

        RuntimeException exception = assertThrows(RuntimeException.class,
                () -> new DiagnosisService(client).diagnose(request()));

        assertEquals("AI service unavailable", exception.getMessage());
    }

    private IncidentRequest request() {
        IncidentRequest request = new IncidentRequest();
        request.setServiceName("payment-service");
        request.setErrorMessage("Database connection timeout");
        request.setLogs("Connection pool exhausted");
        return request;
    }
}
