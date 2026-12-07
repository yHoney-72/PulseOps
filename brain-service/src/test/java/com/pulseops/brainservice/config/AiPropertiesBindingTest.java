package com.pulseops.brainservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = {
        "pulseops.ai.api-key=test-api-key",
        "pulseops.ai.connect-timeout=3s",
        "pulseops.ai.response-timeout=7s",
        "pulseops.ai.temperature=0.35"
})
class AiPropertiesBindingTest {

    @Autowired
    private AiProperties properties;

    @Test
    void bindsConfiguredTimeoutProperties() {
        assertEquals(Duration.ofSeconds(3), properties.getConnectTimeout());
        assertEquals(Duration.ofSeconds(7), properties.getResponseTimeout());
        assertEquals(0.35, properties.getTemperature(), 0.001);
    }
}
