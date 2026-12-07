
package com.pulseops.orderservice.fallback;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

// Handles fallback responses when Payment Service fails.
@Component
public class PaymentFallback {
    private static final Logger log = LoggerFactory.getLogger(PaymentFallback.class);

    public ResponseEntity<String> paymentServiceFallback(Throwable throwable) {
        log.warn("Payment Service unavailable", throwable);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body("Payment Service unavailable");
    }

}
