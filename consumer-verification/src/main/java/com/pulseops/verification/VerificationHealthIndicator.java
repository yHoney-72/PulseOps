package com.pulseops.verification;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("verification")
public class VerificationHealthIndicator implements HealthIndicator {

    private final VerificationHealthState state;

    public VerificationHealthIndicator(VerificationHealthState state) {
        this.state = state;
    }

    @Override
    public Health health() {
        return state.isDegraded()
                ? Health.down().build()
                : Health.up().build();
    }
}
