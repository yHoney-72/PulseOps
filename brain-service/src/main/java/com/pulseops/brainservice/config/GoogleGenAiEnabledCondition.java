package com.pulseops.brainservice.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

public class GoogleGenAiEnabledCondition implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        boolean runtimeConfigurable = context.getEnvironment()
                .getProperty("pulseops.ai.runtime-configurable", Boolean.class, true);
        if (runtimeConfigurable) {
            return true;
        }
        String provider = context.getEnvironment().getProperty("pulseops.ai.provider", "google-gemini");
        boolean enabled = context.getEnvironment().getProperty("pulseops.ai.enabled", Boolean.class, false);
        return enabled && "google-gemini".equalsIgnoreCase(provider.trim());
    }
}
