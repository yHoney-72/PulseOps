package com.pulseops.orderservice;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulseops.orderservice.client.PaymentClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class OrderServiceApplicationTests {

    @Autowired
    private PaymentClient paymentClient;

    @Test
    void contextLoads() {
        assertThat(paymentClient).isNotNull();
    }

}
