package com.pulseops.verification;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("verification")
@RequestMapping("/verification/health")
public class VerificationHealthController {

    private final VerificationHealthState state;
    private final String controlKey;

    public VerificationHealthController(
            VerificationHealthState state,
            @Value("${consumer.verification.control-key:}") String controlKey) {
        this.state = state;
        this.controlKey = controlKey;
    }

    @PostMapping("/{condition}")
    public ResponseEntity<Map<String, String>> setHealth(
            @PathVariable String condition,
            @RequestHeader(name = "X-Consumer-Test-Control-Key", required = false)
                    String suppliedKey) {
        if (!isAuthorized(suppliedKey)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if ("up".equalsIgnoreCase(condition)) {
            state.setDegraded(false);
            return ResponseEntity.ok(Map.of("condition", "UP"));
        }
        if ("down".equalsIgnoreCase(condition)) {
            state.setDegraded(true);
            return ResponseEntity.ok(Map.of("condition", "DOWN"));
        }
        return ResponseEntity.badRequest().build();
    }

    private boolean isAuthorized(String suppliedKey) {
        return controlKey != null && !controlKey.isBlank()
                && MessageDigest.isEqual(
                        controlKey.getBytes(StandardCharsets.UTF_8),
                        (suppliedKey == null ? "" : suppliedKey)
                                .getBytes(StandardCharsets.UTF_8));
    }
}
