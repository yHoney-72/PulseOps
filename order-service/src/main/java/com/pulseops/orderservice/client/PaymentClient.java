package com.pulseops.orderservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

@FeignClient(name = "payment-service")
public  interface PaymentClient   {
    @GetMapping("/api/payments/health")
    public String paymentHealth();

    @GetMapping("/api/payments/slow")
    String slowPayment();
}
