package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cookie-authenticated unsafe requests to the business services need the
 * double-submit CSRF token; everything that has no ambient cookie credential, or
 * that another layer protects, passes through untouched.
 */
class CsrfProtectionIntegrationTest extends GatewayIntegrationTest {

    private static final String TOKEN = "csrf-token-value-1234567890";
    private static final String SESSION = "auth_access=access-jwt; auth_csrf=" + TOKEN;

    /** One unsafe request per business-service route, and the service it must reach. */
    @ParameterizedTest
    @CsvSource({
            "POST,   /api/v1/jobs,                                                  job",
            "PATCH,  /api/v1/jobs/42,                                               job",
            "POST,   /api/v1/candidates,                                            candidate",
            "PUT,    /api/v1/candidates/7,                                          candidate",
            "POST,   /api/v1/applications,                                          application",
            "POST,   /api/v1/applications/my-applications/6c2f1d0e-0000-4000-8000-000000000001/jd-confirmation, application",
            "POST,   /api/v1/jd-confirmation/some-token,                            application",
            "POST,   /api/v1/application-logistics/some-token,                      application",
            "POST,   /api/v1/documents,                                             document",
            "DELETE, /api/v1/documents/6c2f1d0e-0000-4000-8000-000000000001,        document",
            "POST,   /api/v1/interviews,                                            interview",
            "DELETE, /api/v1/interviews/9,                                          interview",
            "POST,   /api/v1/offers/6c2f1d0e-0000-4000-8000-000000000001/withdraw,  offer",
            "POST,   /api/v1/offers/public/respond,                                 offer",
            "POST,   /api/v1/offers/my-offers/by-application/6c2f1d0e-0000-4000-8000-000000000001/respond, offer"
    })
    void cookieAuthenticatedUnsafeRequestNeedsTheToken(String method, String path, String upstream) {
        HttpResponse<String> rejected = send(method, path, Map.of("Cookie", SESSION), "{}");

        assertThat(rejected.statusCode()).isEqualTo(403);
        JsonNode body = json(rejected);
        assertThat(body.get("error").asString()).isEqualTo("CSRF_TOKEN_INVALID");
        assertThat(body.get("path").asString()).isEqualTo(path);
        assertThat(upstreamsHit()).isEmpty();

        HttpResponse<String> accepted = send(method, path, Map.of("Cookie", SESSION, "X-CSRF-Token", TOKEN), "{}");

        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly(upstream);
    }

    @Test
    void wrongTokenIsRejected() {
        HttpResponse<String> response = send("POST", "/api/v1/jobs",
                Map.of("Cookie", SESSION, "X-CSRF-Token", TOKEN + "x"), "{}");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(upstreamsHit()).isEmpty();
    }

    @Test
    void headerWithoutTheCsrfCookieIsRejected() {
        HttpResponse<String> response = send("POST", "/api/v1/jobs",
                Map.of("Cookie", "auth_access=access-jwt", "X-CSRF-Token", TOKEN), "{}");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(upstreamsHit()).isEmpty();
    }

    @Test
    void emptyTokenAndEmptyCookieDoNotMatch() {
        HttpResponse<String> response = send("POST", "/api/v1/jobs",
                Map.of("Cookie", "auth_access=access-jwt; auth_csrf=", "X-CSRF-Token", ""), "{}");

        assertThat(response.statusCode()).isEqualTo(403);
    }

    @ParameterizedTest
    @CsvSource({"GET, /api/v1/jobs", "HEAD, /api/v1/candidates/7", "OPTIONS, /api/v1/applications"})
    void safeMethodsAndPreflightsPassWithTheCookieAlone(String method, String path) {
        HttpResponse<String> response = send(method, path, Map.of("Cookie", SESSION), null);

        assertThat(response.statusCode()).isNotEqualTo(403);
        assertThat(upstreamsHit()).hasSize(1);
    }

    @Test
    void bearerOnlyClientsAreNotAffected() {
        HttpResponse<String> response = send("POST", "/api/v1/jobs",
                Map.of("Authorization", "Bearer access-jwt"), "{}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("job");
    }

    @Test
    void anonymousPublicTokenLinksAreNotAffected() {
        for (String path : List.of("/api/v1/offers/public/respond", "/api/v1/jd-confirmation/some-token",
                "/api/v1/application-logistics/some-token")) {
            assertThat(send("POST", path, Map.of(), "{}").statusCode()).as(path).isEqualTo(200);
        }
    }

    @Test
    void otherCookiesAloneDoNotTriggerTheCheck() {
        HttpResponse<String> response = send("POST", "/api/v1/jobs",
                Map.of("Cookie", "auth_csrf=" + TOKEN + "; theme=dark"), "{}");

        assertThat(response.statusCode()).isEqualTo(200);
    }

    /** Auth Service checks its own routes, with its credential-endpoint exemptions. */
    @ParameterizedTest
    @CsvSource({"POST, /api/v1/auth/login", "POST, /api/v1/auth/refresh", "POST, /api/v1/auth/logout",
            "POST, /api/v1/users/staff", "PUT, /api/v1/roles/recruiter"})
    void authRoutesAreLeftToAuthService(String method, String path) {
        HttpResponse<String> response = send(method, path, Map.of("Cookie", SESSION), "{}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("auth");
    }

    @Test
    void legacyPublicRoutesAreNotAffected() {
        HttpResponse<String> response = send("POST", "/api/v1/careers/apply", Map.of("Cookie", SESSION), "{}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("legacy");
    }

    @Test
    void theTokenItselfIsForwardedUnchanged() {
        send("POST", "/api/v1/jobs", Map.of("Cookie", SESSION, "X-CSRF-Token", TOKEN), "{}");

        assertThat(JOB.onlyRequest().header("X-CSRF-Token")).isEqualTo(TOKEN);
        assertThat(JOB.onlyRequest().header("Cookie")).contains("auth_access=access-jwt");
    }
}
