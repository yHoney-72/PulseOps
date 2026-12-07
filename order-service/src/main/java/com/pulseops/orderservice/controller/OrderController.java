package com.pulseops.orderservice.controller;

import com.pulseops.orderservice.client.PaymentClient;
import com.pulseops.orderservice.fallback.PaymentFallback;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderController {
    private static final Logger log = LoggerFactory.getLogger(OrderController.class);

    private final PaymentClient paymentClient;
    private final PaymentFallback fallback;
    private final CircuitBreaker paymentCircuitBreaker;
    private final Retry paymentRetry;

    public OrderController(PaymentClient paymentClient, PaymentFallback fallback,
                           CircuitBreakerFactory<?, ?> circuitBreakerFactory,
                           RetryRegistry retryRegistry) {
        this.paymentClient = paymentClient;
        this.fallback = fallback;
        this.paymentCircuitBreaker = circuitBreakerFactory.create("paymentService");
        this.paymentRetry = retryRegistry.retry("paymentRetry");
    }

    @GetMapping("/api/orders/health")
    public String orderHealth() {
        return "Order Service is running!";
    }
    @GetMapping("/api/orders/check-payment")
    public ResponseEntity<String> checkPayment() {
        return paymentCircuitBreaker.run(
                () -> ResponseEntity.ok(paymentRetry.executeSupplier(paymentClient::paymentHealth)),
                fallback::paymentServiceFallback
        );
    }
    @PostConstruct
    public void registerRetryEvents() {
        paymentRetry.getEventPublisher()
                .onRetry(event ->
                        log.warn("Payment request retry attempt: {}",
                                event.getNumberOfRetryAttempts())
                );
    }

    @GetMapping("/api/orders/check-payment-timeout")
    public ResponseEntity<String> checkPaymentTimeout() {
        return paymentCircuitBreaker.run(
                () -> ResponseEntity.ok(paymentClient.slowPayment()),
                fallback::paymentServiceFallback
        );
    }

    @GetMapping("/api/orders/verify-null-check")
    public ResponseEntity<String> verifyNullCheck(@RequestParam(required = false) String reference) {
        return ResponseEntity.ok("Ref=" + reference.trim());
    }
}
