package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A response the service actually sent is never rewritten by the gateway's
 * upstream-failure mapping — including a service's own 502/504, which must not
 * be confused with the gateway's.
 */
class ServiceErrorPassthroughIntegrationTest extends GatewayIntegrationTest {

    @ParameterizedTest(name = "service {0} passes through")
    @ValueSource(ints = {400, 404, 409, 500, 502, 503, 504})
    void serviceErrorStatusBodyAndHeadersPassThrough(int status) {
        String body = "{\"timestamp\":\"2026-10-12T09:00:00+05:30\",\"status\":" + status
                + ",\"error\":\"SERVICE_ERROR\",\"message\":\"From the service\",\"path\":\"/api/v1/interviews\",\"details\":[]}";
        INTERVIEW.respondWith(status, Map.of(
                "Content-Type", "application/json",
                "X-Service-Header", "kept"), body.getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> response = send("GET", "/api/v1/interviews?page=1&size=20");

        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).isEqualTo(body);
        assertThat(response.headers().firstValue("X-Service-Header")).hasValue("kept");
        assertThat(response.headers().firstValue("Content-Type")).hasValue("application/json");
    }

    @Test
    void ordinarySuccessPassesThroughUnchanged() {
        HttpResponse<String> response = send("GET", "/api/v1/interviews?page=1&size=20");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"upstream\":\"interview\"}");
    }
}
