package com.pulseops.brainservice;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "pulseops.ai.enabled=false",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false"
        })
class BrainServiceApplicationTests {

    private static final Pattern JAVASCRIPT_ASSET =
            Pattern.compile("src=\"([^\"]+\\.js)\"");

    @Autowired
    private TestRestTemplate restTemplate;

    @LocalServerPort
    private int port;

    @Test
    void contextLoads() {
    }

    @Test
    void servesTheBuiltDashboardFromTheApplicationRoot() {
        String baseUrl = "http://127.0.0.1:" + port;
        ResponseEntity<String> page = restTemplate.getForEntity(baseUrl + "/", String.class);

        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("<div id=\"root\"></div>");

        Matcher asset = JAVASCRIPT_ASSET.matcher(page.getBody());
        assertThat(asset.find()).isTrue();
        ResponseEntity<String> script =
                restTemplate.getForEntity(baseUrl + asset.group(1), String.class);

        assertThat(script.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(script.getBody())
                .contains("Sign in with identity provider")
                .contains("Historical metrics")
                .contains("Operator action history");
    }

}
