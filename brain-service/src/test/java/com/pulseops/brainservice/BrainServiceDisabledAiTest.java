package com.pulseops.brainservice;

import com.pulseops.brainservice.service.DiagnosisService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = {
        "pulseops.ai.enabled=false",
        "pulseops.ai.api-key="
})
class BrainServiceDisabledAiTest {
    @Autowired
    private DiagnosisService diagnosisService;

    @Test
    void disabledAiReturnsExplicitServiceUnavailableError() {
        var exception = assertThrows(RuntimeException.class, () -> {
            var request = new com.pulseops.brainservice.dto.IncidentRequest();
            request.setServiceName("orders");
            request.setErrorMessage("failed");
            diagnosisService.diagnose(request);
        });

        assertEquals("AI diagnosis is disabled", exception.getMessage());
    }
}
