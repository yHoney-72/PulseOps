package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.service.McpOperationsService;
import jakarta.validation.constraints.NotBlank;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/operations")
public class OperationsController {
    private final McpOperationsService operationsService;

    public OperationsController(McpOperationsService operationsService) {
        this.operationsService = operationsService;
    }

    @GetMapping("/health")
    public String health(@RequestParam @NotBlank String serviceName) {
        return operationsService.checkServiceHealth(serviceName);
    }

    @GetMapping("/metric")
    public String metric(@RequestParam @NotBlank String serviceName,
                         @RequestParam @NotBlank String metricName) {
        return operationsService.getServiceMetric(serviceName, metricName);
    }
}
