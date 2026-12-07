package com.pulseops.verification;

import com.pulseops.starter.annotation.EnablePulseOps;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@EnablePulseOps
public class ConsumerVerificationApplication {

    public static void main(String[] args) {
        SpringApplication.run(ConsumerVerificationApplication.class, args);
    }
}
