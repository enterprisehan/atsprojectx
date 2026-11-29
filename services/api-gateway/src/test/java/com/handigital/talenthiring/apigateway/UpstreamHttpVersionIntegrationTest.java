package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream.RecordedRequest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway talks plain HTTP/1.1 to every upstream and never asks one to
 * switch protocols. The JDK client's default would add
 * {@code Connection: Upgrade, HTTP2-Settings} and {@code Upgrade: h2c} to every
 * request; the legacy backend's Uvicorn answers such a request that has a body
 * with 400 "Invalid HTTP request received", which broke the legacy POST routes
 * against the real backend.
 */
class UpstreamHttpVersionIntegrationTest extends GatewayIntegrationTest {

    @Test
    void legacyPostWithABodyCarriesNoProtocolUpgradeRequest() {
        send("POST", "/api/v1/rate-card-response/some-token/accept",
                Map.of("Content-Type", "application/json"), "{\"comment\":\"ok\"}");

        RecordedRequest received = LEGACY.onlyRequest();
        assertNoUpgradeRequest(received);
        assertThat(received.body()).isEqualTo("{\"comment\":\"ok\"}");
    }

    @Test
    void javaServiceRequestsCarryNoProtocolUpgradeRequest() {
        send("POST", "/api/v1/auth/login", Map.of("Content-Type", "application/json"), "{}");
        send("GET", "/api/v1/jobs");

        assertNoUpgradeRequest(AUTH.onlyRequest());
        assertNoUpgradeRequest(JOB.onlyRequest());
    }

    private static void assertNoUpgradeRequest(RecordedRequest received) {
        assertThat(received.headers()).doesNotContainKeys("upgrade", "http2-settings");
        String connection = received.header("connection");
        assertThat(connection == null ? "" : connection).doesNotContainIgnoringCase("upgrade");
    }
}
