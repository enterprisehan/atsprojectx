package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Health is served on the management port only, and that port proxies nothing. */
class ManagementPortIntegrationTest extends GatewayIntegrationTest {

    @Value("${local.management.port}")
    int managementPort;

    @Test
    void managementPortIsSeparateFromGatewayPort() {
        assertThat(managementPort).isPositive().isNotEqualTo(gatewayPort);
    }

    @Test
    void healthIsServedOnManagementPort() {
        HttpResponse<String> response = sendTo(managementPort, "GET", "/actuator/health", Map.of(), null);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("status").asString()).isEqualTo("UP");
        // show-details: never — no component breakdown leaks.
        assertThat(json(response).has("components")).isFalse();
    }

    @Test
    void onlyHealthIsExposedOnManagementPort() {
        assertThat(sendTo(managementPort, "GET", "/actuator/env", Map.of(), null).statusCode()).isEqualTo(404);
        assertThat(sendTo(managementPort, "GET", "/actuator/beans", Map.of(), null).statusCode()).isEqualTo(404);
    }

    @Test
    void healthIsNotServedOnGatewayPort() {
        HttpResponse<String> response = send("GET", "/actuator/health");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(json(response).get("error").asString()).isEqualTo("NOT_FOUND");
    }

    @Test
    void managementPortDoesNotProxyApiRoutes() {
        HttpResponse<String> response = sendTo(managementPort, "GET", "/api/v1/jobs", Map.of(), null);

        assertThat(response.statusCode()).isNotEqualTo(200);
        assertThat(upstreamsHit()).isEmpty();
    }
}
