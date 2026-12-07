package com.pulseops.mcp_server;

import com.pulseops.mcp_server.config.PulseOpsServicesProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class McpServerApplicationTests {

	@Autowired
	private PulseOpsServicesProperties properties;

	@Test
	void contextLoads() {
	}

	@Test
	void yamlBindsPaymentContainerNameIntoDockerAllowlist() {
		assertEquals("pulseops-payment", properties.containers().get("payment-service"));
	}

	@Test
	void yamlBindsEurekaServiceUrlToExpectedServiceName() {
		assertEquals("http://localhost:8761", properties.services().get("eureka-server"));
	}

}
