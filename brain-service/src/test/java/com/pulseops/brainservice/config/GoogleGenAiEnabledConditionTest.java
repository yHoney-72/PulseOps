package com.pulseops.brainservice.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.mock.env.MockEnvironment;

class GoogleGenAiEnabledConditionTest {

    @Test
    void matchesAtStartupWhenAiDisabledSoRuntimeToggleCanEnableGemini() {
        ConditionContext context = mock(ConditionContext.class);
        MockEnvironment env = new MockEnvironment()
                .withProperty("pulseops.ai.enabled", "false")
                .withProperty("pulseops.ai.provider", "google-gemini");
        when(context.getEnvironment()).thenReturn(env);

        assertTrue(new GoogleGenAiEnabledCondition()
                .matches(context, mock(AnnotatedTypeMetadata.class)));
    }

    @Test
    void respectsExplicitDisableWhenRuntimeReconfigurationIsTurnedOff() {
        ConditionContext context = mock(ConditionContext.class);
        MockEnvironment env = new MockEnvironment()
                .withProperty("pulseops.ai.runtime-configurable", "false")
                .withProperty("pulseops.ai.enabled", "false")
                .withProperty("pulseops.ai.provider", "google-gemini");
        when(context.getEnvironment()).thenReturn(env);

        assertFalse(new GoogleGenAiEnabledCondition()
                .matches(context, mock(AnnotatedTypeMetadata.class)));
    }
}
