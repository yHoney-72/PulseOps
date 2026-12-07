package com.pulseops.starter.agent;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.starter.config.PulseOpsProperties;
import com.pulseops.starter.diagnostics.PulseOpsObservabilityCollector;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class PulseOpsObservabilityAgentTest {

    @Test
    void collectorFailureDoesNotEscapeIntoOrCrashTheConsumerApplication() {
        PulseOpsProperties properties = new PulseOpsProperties();
        properties.setServerUrl("http://127.0.0.1:8084");
        PulseOpsRegistrationAgent registrationAgent = mock(PulseOpsRegistrationAgent.class);
        when(registrationAgent.isRegistered()).thenReturn(true);
        when(registrationAgent.getRegisteredInstanceId()).thenReturn("LOCAL_JVM:test-instance");
        PulseOpsObservabilityCollector collector = mock(PulseOpsObservabilityCollector.class);
        when(collector.collect("LOCAL_JVM:test-instance"))
                .thenThrow(new IllegalStateException("collector unavailable"));
        PulseOpsObservabilityAgent agent = new PulseOpsObservabilityAgent(
                properties,
                new MockEnvironment(),
                new ObjectMapper(),
                registrationAgent,
                collector);

        assertThatCode(agent::collectAndSend).doesNotThrowAnyException();
        assertThatCode(agent::shutdown).doesNotThrowAnyException();
    }

    @Test
    void schedulerStopsGracefullyWhenShutDownBeforeStartup() {
        PulseOpsObservabilityAgent agent = new PulseOpsObservabilityAgent(
                new PulseOpsProperties(),
                new MockEnvironment(),
                new ObjectMapper(),
                mock(PulseOpsRegistrationAgent.class),
                mock(PulseOpsObservabilityCollector.class));

        assertThatCode(agent::shutdown).doesNotThrowAnyException();
    }
}
