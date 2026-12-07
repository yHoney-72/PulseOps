package com.pulseops.starter.web;

import com.pulseops.starter.agent.PulseOpsRegistrationAgent;
import com.pulseops.starter.diagnostics.PulseOpsMetricsSnapshot;
import com.pulseops.starter.diagnostics.PulseOpsObservabilityCollector;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/pulseops/metrics")
public class PulseOpsMetricsEndpoint {

    private final PulseOpsObservabilityCollector collector;
    private final PulseOpsRegistrationAgent registrationAgent;

    public PulseOpsMetricsEndpoint(
            PulseOpsObservabilityCollector collector,
            PulseOpsRegistrationAgent registrationAgent) {
        this.collector = collector;
        this.registrationAgent = registrationAgent;
    }

    @GetMapping
    public PulseOpsMetricsSnapshot metrics() {
        return collector.collect(registrationAgent.getRegisteredInstanceId());
    }
}
