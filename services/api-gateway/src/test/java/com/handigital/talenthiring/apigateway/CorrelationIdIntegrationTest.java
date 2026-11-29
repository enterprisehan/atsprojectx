package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway picks one correlation ID per request, returns it to the client,
 * forwards the same value to the service, and never forwards a client value it
 * did not accept.
 */
class CorrelationIdIntegrationTest extends GatewayIntegrationTest {

    private static final String UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private static String responseId(HttpResponse<String> response) {
        return response.headers().firstValue("X-Correlation-Id").orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(strings = {"trace-xyz-123", "6c2f1d0e-0000-4000-8000-000000000001", "a", "req.42:retry_1"})
    void acceptableClientIdIsForwardedAndReturned(String id) {
        HttpResponse<String> response = send("GET", "/api/v1/jobs", Map.of("X-Correlation-Id", id), null);

        assertThat(responseId(response)).isEqualTo(id);
        assertThat(JOB.onlyRequest().header("X-Correlation-Id")).isEqualTo(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", "-starts-with-dash", "<script>", "quote\"inside", "comma,separated",
            "x1234567890123456789012345678901234567890123456789012345678901234"})
    void unacceptableClientIdIsReplacedEverywhere(String id) {
        HttpResponse<String> response = send("GET", "/api/v1/jobs", Map.of("X-Correlation-Id", id), null);

        String chosen = responseId(response);
        assertThat(chosen).matches(UUID_PATTERN).isNotEqualTo(id);
        assertThat(JOB.onlyRequest().header("X-Correlation-Id")).isEqualTo(chosen);
    }

    @Test
    void missingIdIsGeneratedAndTheSameValueReachesTheService() {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login", Map.of(), "{}");

        String chosen = responseId(response);
        assertThat(chosen).matches(UUID_PATTERN);
        assertThat(AUTH.onlyRequest().header("X-Correlation-Id")).isEqualTo(chosen);
    }

    @Test
    void eachRequestGetsItsOwnGeneratedId() {
        String first = responseId(send("GET", "/api/v1/jobs"));
        String second = responseId(send("GET", "/api/v1/jobs"));

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void gatewayGeneratedErrorsCarryTheId() {
        HttpResponse<String> notMigrated = send("GET", "/api/v1/settings", Map.of("X-Correlation-Id", "trace-404"), null);
        assertThat(notMigrated.statusCode()).isEqualTo(404);
        assertThat(responseId(notMigrated)).isEqualTo("trace-404");

        HttpResponse<String> csrfRejected = send("POST", "/api/v1/jobs",
                Map.of("Cookie", "auth_access=jwt; auth_csrf=t", "X-Correlation-Id", "trace-403"), "{}");
        assertThat(csrfRejected.statusCode()).isEqualTo(403);
        assertThat(responseId(csrfRejected)).isEqualTo("trace-403");
    }

    @Test
    void responseCarriesExactlyOneId() {
        HttpResponse<String> response = send("GET", "/api/v1/jobs", Map.of("X-Correlation-Id", "trace-one"), null);

        assertThat(response.headers().allValues("X-Correlation-Id")).containsExactly("trace-one");
    }
}
