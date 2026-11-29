package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service that answers too slowly. The read timeout is shortened to 500 ms
 * for this test (production default 120 s, GATEWAY_READ_TIMEOUT).
 */
@TestPropertySource(properties = "spring.http.clients.read-timeout=500ms")
class UpstreamTimeoutIntegrationTest extends GatewayIntegrationTest {

    @Test
    void noResponseWithinReadTimeoutIsA504() {
        JOB.respondAfter(Duration.ofSeconds(3));

        long started = System.nanoTime();
        HttpResponse<String> response = send("GET", "/api/v1/jobs?size=5");
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(response.statusCode()).isEqualTo(504);
        assertThat(elapsed).isLessThan(Duration.ofMillis(2500));
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                contentType -> assertThat(contentType).startsWith("application/json"));
        JsonNode body = json(response);
        assertThat(body.get("status").asInt()).isEqualTo(504);
        assertThat(body.get("error").asString()).isEqualTo("UPSTREAM_TIMEOUT");
        assertThat(body.get("message").asString())
                .isEqualTo("The service did not respond in time. Please try again later.");
        assertThat(body.get("path").asString()).isEqualTo("/api/v1/jobs");
        assertThat(body.get("timestamp").asString()).isNotBlank();
        assertThat(body.get("details").size()).isZero();
        String port = JOB.url().substring(JOB.url().lastIndexOf(':') + 1);
        assertThat(response.body()).doesNotContain(
                port, "localhost", "127.0.0.1", "HttpTimeoutException", "ResourceAccessException",
                "timed out", "java.", "trace", "exception");
    }

    @Test
    void slowResponseWithinReadTimeoutPassesThroughUnchanged() {
        JOB.respondAfter(Duration.ofMillis(100));

        HttpResponse<String> response = send("GET", "/api/v1/jobs");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"upstream\":\"job\"}");
    }
}
