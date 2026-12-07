package com.pulseops.verification;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("verification")
public class VerificationHealthState {

    private final AtomicBoolean degraded = new AtomicBoolean();

    public boolean isDegraded() {
        return degraded.get();
    }

    public void setDegraded(boolean value) {
        degraded.set(value);
    }
}
