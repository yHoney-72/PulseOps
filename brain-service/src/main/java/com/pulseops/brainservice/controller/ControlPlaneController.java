package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.dto.ControlPlaneInstanceView;
import com.pulseops.brainservice.dto.ControlPlaneServiceView;
import com.pulseops.brainservice.service.ControlPlaneService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/control-plane")
public class ControlPlaneController {

    private final ControlPlaneService controlPlaneService;

    @Value("${pulseops.security.operator-api-key:}")
    private String apiKey = "";

    public ControlPlaneController(ControlPlaneService controlPlaneService) {
        this.controlPlaneService = controlPlaneService;
    }

    @GetMapping("/services")
    public ResponseEntity<List<ControlPlaneServiceView>> services(
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(controlPlaneService.listServices());
    }

    @GetMapping("/services/{serviceName}")
    public ResponseEntity<ControlPlaneServiceView> service(
            @PathVariable String serviceName,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return controlPlaneService.getService(serviceName)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/services/{serviceName}/instances")
    public ResponseEntity<List<ControlPlaneInstanceView>> instances(
            @PathVariable String serviceName,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return controlPlaneService.listInstances(serviceName)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/instances/{instanceId}")
    public ResponseEntity<ControlPlaneInstanceView> instance(
            @PathVariable String instanceId,
            @RequestHeader(name = "X-PulseOps-Operator-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return controlPlaneService.getInstance(instanceId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private boolean isAuthorized(String requestApiKey) {
        return apiKey != null && !apiKey.isBlank()
                && MessageDigest.isEqual(
                        apiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8));
    }
}
