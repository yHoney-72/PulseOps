package com.pulseops.paymentservice.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    @GetMapping("/health")
    public String paymentHealth() {
        return "Payment Service is running!";
    }

    @GetMapping("/calculate-fee")
    public double calculateFee(@RequestParam(required = false) Double amount) {
        return calculateProcessingFee(amount);
    }

    public double calculateProcessingFee(Double amount) {
        if (amount == null) {
            return 0.0;
        }
        return amount.doubleValue() * 0.02;
    }

    @GetMapping("/slow")
    public String slowPayment() throws InterruptedException {
        Thread.sleep(5000);
        return "Payment response received!";
    }
}
