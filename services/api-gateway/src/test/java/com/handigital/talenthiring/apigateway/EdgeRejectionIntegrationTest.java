package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Paths the gateway answers itself: internal and actuator paths are never
 * exposed, and unmigrated API endpoints get one consistent JSON 404 instead of
 * a fallback to the legacy backend.
 */
class EdgeRejectionIntegrationTest extends GatewayIntegrationTest {

    @ParameterizedTest(name = "{0} {1} -> 404 {2}")
    @CsvSource({
            // Service-to-service endpoints, including Notification's only endpoint.
            "POST, /internal/v1/notifications, NOT_FOUND",
            "POST, /internal/v1/applications/5d2a/offer-outcome, NOT_FOUND",
            "POST, /internal/v1/candidate-accounts/provision, NOT_FOUND",
            "GET, /internal/v1/candidates/12/account-contact, NOT_FOUND",
            // Actuator lives only on the management port.
            "GET, /actuator/health, NOT_FOUND",
            "GET, /actuator, NOT_FOUND",
            // Unmigrated API areas. Legacy APIs that need a session are not routed
            // to the legacy backend (it rejects the Java session).
            "GET, /api/v1/settings, ENDPOINT_NOT_MIGRATED",
            "GET, /api/v1/analytics/overview, ENDPOINT_NOT_MIGRATED",
            "GET, /api/v1/dashboard/overview, ENDPOINT_NOT_MIGRATED",
            "GET, /api/v1/kyc, ENDPOINT_NOT_MIGRATED",
            // Legacy public routes are method-specific: a wrong method is not routed.
            "GET, /api/v1/rate-card-response/opaque/accept, ENDPOINT_NOT_MIGRATED",
            "GET, /api/v1/search?q=x, ENDPOINT_NOT_MIGRATED",
            "POST, /api/v1/careers/jobs, ENDPOINT_NOT_MIGRATED",
            "GET, /api/v1/notifications, ENDPOINT_NOT_MIGRATED",
            "POST, /api/v1/audit/events, ENDPOINT_NOT_MIGRATED",
            // Outside the API entirely.
            "GET, /, NOT_FOUND",
            "GET, /index.html, NOT_FOUND"
    })
    void answersWithJsonNotFoundAndReachesNoService(String method, String path, String error) {
        HttpResponse<String> response = send(method, path, java.util.Map.of(), method.equals("GET") ? null : "{}");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                contentType -> assertThat(contentType).startsWith("application/json"));
        JsonNode body = json(response);
        assertThat(body.get("status").asInt()).isEqualTo(404);
        assertThat(body.get("error").asString()).isEqualTo(error);
        assertThat(body.get("message").asString()).isNotBlank();
        assertThat(body.get("path").asString()).isEqualTo(path.contains("?") ? path.substring(0, path.indexOf('?')) : path);
        assertThat(body.get("timestamp").asString()).isNotBlank();
        assertThat(body.get("details").isArray()).isTrue();
        assertThat(upstreamsHit()).isEmpty();
    }
}
