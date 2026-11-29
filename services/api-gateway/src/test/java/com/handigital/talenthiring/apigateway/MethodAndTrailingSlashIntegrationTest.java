package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Edge cases of request matching: a trailing slash on the Offer Service create
 * route, and the HEAD and OPTIONS methods.
 */
class MethodAndTrailingSlashIntegrationTest extends GatewayIntegrationTest {

    /**
     * The route matches {@code /api/v1/offers} exactly. The Vite proxy's
     * {@code ^/api/v1/offers/?$} also accepted a trailing slash; the gateway does
     * not, and the frontend never sends one.
     */
    @Test
    void offerCreateWithTrailingSlashIsNotRouted() {
        HttpResponse<String> response = send("POST", "/api/v1/offers/", Map.of("X-Offer-Api", "java"), "{}");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(json(response).get("error").asString()).isEqualTo("ENDPOINT_NOT_MIGRATED");
        assertThat(upstreamsHit()).isEmpty();
    }

    @Test
    void headOnARouteIsProxiedAsHead() {
        HttpResponse<String> response = send("HEAD", "/api/v1/jobs");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEmpty();
        assertThat(JOB.onlyRequest().method()).isEqualTo("HEAD");
    }

    @Test
    void headOnAnUnmigratedPathIsANotFoundWithoutBody() {
        HttpResponse<String> response = send("HEAD", "/api/v1/settings");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEmpty();
        assertThat(upstreamsHit()).isEmpty();
    }

    @Test
    void plainOptionsOnARouteIsProxied() {
        HttpResponse<String> response = send("OPTIONS", "/api/v1/jobs");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JOB.onlyRequest().method()).isEqualTo("OPTIONS");
    }

    /**
     * A CORS preflight is answered by Spring MVC in the gateway itself (the
     * gateway has no CORS configuration) and never reaches the service. Same-origin
     * browser traffic sends no preflight; cross-origin CORS is a later decision.
     */
    @Test
    void corsPreflightIsAnsweredByTheGatewayWithoutCorsHeaders() {
        HttpResponse<String> response = send("OPTIONS", "/api/v1/jobs", Map.of(
                "Origin", "http://localhost:5173",
                "Access-Control-Request-Method", "POST"), null);

        assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        assertThat(upstreamsHit()).isEmpty();
    }
}
