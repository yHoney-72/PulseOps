package com.pulseops.paymentservice;

import com.pulseops.paymentservice.controller.PaymentController;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PaymentFeeTest {

    private final PaymentController paymentController = new PaymentController();

    @Test
    void nullAmountHasNoProcessingFee() {
        assertEquals(0.0, paymentController.calculateProcessingFee(null), 0.000001);
    }

    @Test
    void omittedAmountHasNoProcessingFee() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(paymentController).build();

        mockMvc.perform(get("/api/payments/calculate-fee"))
                .andExpect(status().isOk())
                .andExpect(content().string("0.0"));
    }

    @Test
    void calculatesTwoPercentProcessingFee() {
        assertEquals(2.0, paymentController.calculateProcessingFee(100.0), 0.000001);
    }
}
