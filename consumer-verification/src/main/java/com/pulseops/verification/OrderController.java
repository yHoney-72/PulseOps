package com.pulseops.verification;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderController {

    @GetMapping("/api/orders/{orderId}")
    public OrderView getOrder(@PathVariable String orderId) {
        return new OrderView(orderId, "ACCEPTED");
    }

    public record OrderView(String orderId, String status) {
    }
}
