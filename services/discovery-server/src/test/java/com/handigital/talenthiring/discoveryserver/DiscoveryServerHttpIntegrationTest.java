package com.handigital.talenthiring.discoveryserver;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.handigital.talenthiring.discoveryserver.TestCredentials.CLIENT_PASSWORD;
import static com.handigital.talenthiring.discoveryserver.TestCredentials.CLIENT_USERNAME;
import static com.handigital.talenthiring.discoveryserver.TestCredentials.DASHBOARD_PASSWORD;
import static com.handigital.talenthiring.discoveryserver.TestCredentials.DASHBOARD_USERNAME;
import static org.assertj.core.api.Assertions.assertThat;

/** Health, actuator and the dashboard boundary (form login, session, CSRF) over real HTTP. */
@ExtendWith(OutputCaptureExtension.class)
class DiscoveryServerHttpIntegrationTest extends SecuredServerIntegrationTest {

    @Test
    void healthIsPublicAndUpWithoutDetails() throws Exception {
        HttpResponse<String> response = get("/actuator/health", Map.of("Accept", "application/json"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
        // show-details: never — no component breakdown leaks.
        assertThat(response.body()).doesNotContain("components");
    }

    @Test
    void otherActuatorEndpointsAreInaccessible() throws Exception {
        for (String path : List.of("/actuator/env", "/actuator/beans")) {
            // Unauthenticated: sent to the login page, nothing served.
            HttpResponse<String> anonymous = get(path, Map.of("Accept", "application/json"));
            assertThat(anonymous.statusCode()).isEqualTo(302);
            assertThat(anonymous.headers().firstValue("Location")).hasValueSatisfying(
                    location -> assertThat(location).endsWith("/login"));

            // Signed in to the dashboard: still not exposed.
            String session = loginCookie(DASHBOARD_USERNAME, DASHBOARD_PASSWORD);
            assertThat(get(path, Map.of("Cookie", session, "Accept", "application/json")).statusCode())
                    .isEqualTo(404);
        }
    }

    @Test
    void unauthenticatedDashboardIsRedirectedToLogin() throws Exception {
        for (String path : List.of("/", "/lastn", "/eureka/css/wro.css")) {
            HttpResponse<String> response = get(path, Map.of("Accept", "text/html"));

            assertThat(response.statusCode()).as(path).isEqualTo(302);
            assertThat(response.headers().firstValue("Location")).hasValueSatisfying(
                    location -> assertThat(location).endsWith("/login"));
            assertThat(response.body()).doesNotContain("Eureka");
        }
    }

    @Test
    void dashboardWorksAfterLogin() throws Exception {
        String session = loginCookie(DASHBOARD_USERNAME, DASHBOARD_PASSWORD);

        HttpResponse<String> dashboard = get("/", Map.of("Cookie", session, "Accept", "text/html"));
        assertThat(dashboard.statusCode()).isEqualTo(200);
        assertThat(dashboard.body()).contains("<title>Eureka</title>");

        assertThat(get("/eureka/css/wro.css", Map.of("Cookie", session)).statusCode()).isEqualTo(200);
    }

    @Test
    void wrongDashboardPasswordIsRejected() throws Exception {
        HttpResponse<String> response = submitLogin(openLoginPage(), DASHBOARD_USERNAME, "wrong-" + DASHBOARD_PASSWORD, true);

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/login?error"));
    }

    @Test
    void registryClientAccountCannotUseDashboard() throws Exception {
        String session = loginCookie(CLIENT_USERNAME, CLIENT_PASSWORD);

        assertThat(get("/", Map.of("Cookie", session, "Accept", "text/html")).statusCode()).isEqualTo(403);
    }

    @Test
    void loginWithoutCsrfTokenIsRejected() throws Exception {
        HttpResponse<String> response = submitLogin(openLoginPage(), DASHBOARD_USERNAME, DASHBOARD_PASSWORD, false);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().allValues("Set-Cookie")).noneMatch(cookie -> cookie.startsWith("JSESSIONID="));
    }

    @Test
    void logoutWithoutValidCsrfTokenIsRejected() throws Exception {
        String session = loginCookie(DASHBOARD_USERNAME, DASHBOARD_PASSWORD);
        Map<String, String> form = Map.of("Cookie", session, "Content-Type", "application/x-www-form-urlencoded");

        assertThat(send("POST", "/logout", form, "").statusCode()).isEqualTo(403);
        assertThat(send("POST", "/logout", form, "_csrf=not-a-valid-token").statusCode()).isEqualTo(403);
        // Both attempts left the session signed in.
        assertThat(get("/", Map.of("Cookie", session, "Accept", "text/html")).statusCode()).isEqualTo(200);

        // Control: with the token from the logout page, the same session is signed out.
        String token = csrfToken(get("/logout", Map.of("Cookie", session, "Accept", "text/html")));
        HttpResponse<String> logout = send("POST", "/logout", form, "_csrf=" + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(logout.statusCode()).isEqualTo(302);
        assertThat(logout.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).endsWith("/login?logout"));
        assertThat(get("/", Map.of("Cookie", session, "Accept", "text/html")).statusCode()).isEqualTo(302);
    }

    @Test
    void dashboardBasicAuthIsNotAccepted() throws Exception {
        // The dashboard is form login only, so browsers never cache Basic credentials for it.
        HttpResponse<String> response = get("/", Map.of(
                "Authorization", basic(DASHBOARD_USERNAME, DASHBOARD_PASSWORD), "Accept", "text/html"));

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("WWW-Authenticate")).isEmpty();
    }

    @Test
    void directRequestToErrorPageStillRequiresLogin() throws Exception {
        assertThat(get("/error", Map.of("Accept", "text/html")).statusCode()).isEqualTo(302);
    }

    @Test
    void credentialsNeverAppearInResponsesOrLogs(CapturedOutput output) throws Exception {
        List<HttpResponse<String>> responses = new ArrayList<>();
        LoginPage page = openLoginPage();
        responses.add(submitLogin(page, DASHBOARD_USERNAME, DASHBOARD_PASSWORD + "x", true));
        responses.add(submitLogin(openLoginPage(), CLIENT_USERNAME, CLIENT_PASSWORD, false));
        responses.add(submitLogin(openLoginPage(), DASHBOARD_USERNAME, DASHBOARD_PASSWORD, true));
        responses.add(get("/", Map.of("Authorization", basic(DASHBOARD_USERNAME, DASHBOARD_PASSWORD))));

        assertNoCredentials(responses);
        assertNoCredentials(output.getAll());
        assertThat(output.getAll()).doesNotContain("Using generated security password");
    }
}
