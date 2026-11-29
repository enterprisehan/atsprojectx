package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream;
import com.handigital.talenthiring.apigateway.support.StubUpstream.RecordedRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Every migrated prefix reaches its owning service, with path and query unchanged. */
class RouteMappingIntegrationTest extends GatewayIntegrationTest {

    static Stream<Arguments> routes() {
        return Stream.of(
                Arguments.of("POST", "/api/v1/auth/login", AUTH),
                Arguments.of("POST", "/api/v1/auth/refresh", AUTH),
                Arguments.of("GET", "/api/v1/auth/verify/abc", AUTH),
                Arguments.of("GET", "/api/v1/users/me", AUTH),
                Arguments.of("GET", "/api/v1/users/staff?page=2&size=20", AUTH),
                Arguments.of("GET", "/api/v1/roles", AUTH),
                Arguments.of("GET", "/api/v1/roles/modules", AUTH),
                Arguments.of("GET", "/api/v1/jobs", JOB),
                Arguments.of("GET", "/api/v1/jobs?status=OPEN&size=10&page=1", JOB),
                Arguments.of("PATCH", "/api/v1/jobs/7f1c/status", JOB),
                Arguments.of("GET", "/api/v1/analytics/requirements-report", JOB),
                Arguments.of("GET", "/api/v1/candidates/search?q=a%20b&size=5", CANDIDATE),
                Arguments.of("GET", "/api/v1/candidates/12/resume", CANDIDATE),
                Arguments.of("GET", "/api/v1/candidates/export", CANDIDATE),
                Arguments.of("GET", "/api/v1/applications", APPLICATION),
                Arguments.of("GET", "/api/v1/applications/queues/screening?page=1&size=20", APPLICATION),
                Arguments.of("PATCH", "/api/v1/applications/5d2a/status", APPLICATION),
                Arguments.of("GET", "/api/v1/jd-confirmation/opaque-token", APPLICATION),
                Arguments.of("POST", "/api/v1/application-logistics/opaque-token", APPLICATION),
                Arguments.of("POST", "/api/v1/documents/upload", DOCUMENT),
                Arguments.of("GET", "/api/v1/documents/9b1e/download", DOCUMENT),
                Arguments.of("GET", "/api/v1/interviews?page=1&size=20", INTERVIEW),
                Arguments.of("DELETE", "/api/v1/interviews/3c4d?reason=clash", INTERVIEW),
                Arguments.of("POST", "/api/v1/ai/parse-resume", AI),
                Arguments.of("POST", "/api/v1/ai/match", AI),
                Arguments.of("POST", "/api/v1/ai/match-batch", AI),
                Arguments.of("POST", "/api/v1/ai/questions", AI),
                Arguments.of("POST", "/api/v1/ai/market-salary", AI),
                Arguments.of("GET", "/api/v1/audit", AUDIT),
                Arguments.of("GET", "/api/v1/audit?limit=200", AUDIT),
                Arguments.of("GET", "/api/v1/audit/123", AUDIT));
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @MethodSource("routes")
    void routesToOwningServiceWithPathAndQueryUnchanged(String method, String pathAndQuery, StubUpstream expected) {
        HttpResponse<String> response = send(method, pathAndQuery);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json(response).get("upstream").asString()).isEqualTo(expected.name());
        assertThat(upstreamsHit()).containsExactly(expected.name());
        RecordedRequest received = expected.onlyRequest();
        assertThat(received.method()).isEqualTo(method);
        assertThat(received.rawPathAndQuery()).isEqualTo(pathAndQuery);
    }

    @Test
    void forwardsHostCookiesAuthorizationCsrfAndTenantHeadersUnchanged() {
        send("POST", "/api/v1/applications/5d2a/status", Map.of(
                "Cookie", "auth_access=test-access; auth_csrf=test-csrf",
                "Authorization", "Bearer test-bearer",
                "X-CSRF-Token", "test-csrf",
                "X-Tenant-Id", "tenant-a"), "{\"action\":\"screening.select\"}");

        RecordedRequest received = APPLICATION.onlyRequest();
        // The browser's Host, not the upstream's address: keeps downstream
        // CORS checks same-origin, as the Vite proxy does with changeOrigin: false.
        assertThat(received.header("Host")).isEqualTo("localhost:" + gatewayPort);
        assertThat(received.header("Cookie")).isEqualTo("auth_access=test-access; auth_csrf=test-csrf");
        assertThat(received.header("Authorization")).isEqualTo("Bearer test-bearer");
        assertThat(received.header("X-CSRF-Token")).isEqualTo("test-csrf");
        assertThat(received.header("X-Tenant-Id")).isEqualTo("tenant-a");
        assertThat(received.body()).isEqualTo("{\"action\":\"screening.select\"}");
        // The gateway must not invent identity headers.
        assertThat(received.headers()).doesNotContainKeys("x-user-id");
    }

    @Test
    void returnsEverySetCookieUnchanged() {
        AUTH.respondWith(200, "{\"status\":\"success\"}",
                "auth_access=a1; Path=/api; HttpOnly; SameSite=Lax",
                "auth_refresh=r1; Path=/api/v1/auth/refresh; HttpOnly; SameSite=Lax",
                "auth_csrf=c1; Path=/; SameSite=Lax");

        HttpResponse<String> response = send("POST", "/api/v1/auth/login", Map.of(),
                "{\"username\":\"u\",\"password\":\"p\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues("Set-Cookie")).containsExactlyInAnyOrder(
                "auth_access=a1; Path=/api; HttpOnly; SameSite=Lax",
                "auth_refresh=r1; Path=/api/v1/auth/refresh; HttpOnly; SameSite=Lax",
                "auth_csrf=c1; Path=/; SameSite=Lax");
    }

    @Test
    void passesUpstreamErrorStatusAndBodyThrough() {
        String error = "{\"status\":403,\"error\":\"FORBIDDEN\",\"message\":\"Not yours\",\"details\":[]}";
        JOB.respondWith(403, error);

        HttpResponse<String> response = send("DELETE", "/api/v1/jobs/7f1c");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).isEqualTo(error);
    }
}
