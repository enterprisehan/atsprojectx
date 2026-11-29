package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Only the legacy APIs that work without a session reach the legacy backend,
 * each by its exact method and path. Every legacy API that needs a legacy
 * session keeps the gateway's ENDPOINT_NOT_MIGRATED 404: the legacy backend
 * rejects the Java session with 401, which the frontend would treat as an
 * expired session and log the user out.
 */
class LegacyRoutingIntegrationTest extends GatewayIntegrationTest {

    @ParameterizedTest(name = "{0} {1} -> legacy")
    @CsvSource({
            "GET, /api/v1/careers/jobs",
            "GET, /api/v1/careers/jobs?offset=0&limit=50",
            "POST, /api/v1/careers/apply",
            "GET, /api/v1/rate-card-response/opaque-token",
            "POST, /api/v1/rate-card-response/opaque-token/accept",
            "POST, /api/v1/rate-card-response/opaque-token/request-revision"
    })
    void routesPublicLegacyApisToTheLegacyBackend(String method, String pathAndQuery) {
        HttpResponse<String> response = send(method, pathAndQuery, java.util.Map.of(), method.equals("GET") ? null : "{}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("legacy");
        assertThat(LEGACY.onlyRequest().rawPathAndQuery()).isEqualTo(pathAndQuery);
        assertThat(LEGACY.onlyRequest().method()).isEqualTo(method);
    }

    @ParameterizedTest(name = "{0} {1} -> not migrated")
    @CsvSource({
            // Legacy APIs that need a legacy session.
            "GET, /api/v1/settings",
            "POST, /api/v1/settings",
            "GET, /api/v1/search?q=a",
            "GET, /api/v1/analytics/overview",
            "GET, /api/v1/offers?candidate_id=1",
            "POST, /api/v1/offers/7/onboard",
            // Near misses of the public routes.
            "GET, /api/v1/careers/apply",
            "PUT, /api/v1/careers/jobs",
            "GET, /api/v1/rate-card-response/a/b",
            "POST, /api/v1/rate-card-response/opaque-token"
    })
    void keepsSessionBoundLegacyApisOffTheLegacyBackend(String method, String pathAndQuery) {
        HttpResponse<String> response = send(method, pathAndQuery, java.util.Map.of(), method.equals("GET") ? null : "{}");

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(json(response).get("error").asString()).isEqualTo("ENDPOINT_NOT_MIGRATED");
        assertThat(upstreamsHit()).isEmpty();
    }
}
