package com.handigital.talenthiring.discoveryserver;

import com.netflix.eureka.EurekaServerContext;
import com.netflix.eureka.EurekaServerContextHolder;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.netflix.eureka.server.EurekaServerInitializerConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real server on a random port with {@link TestCredentials}, over real HTTP.
 * Subclasses share one application context. The bind address is pinned so
 * DISCOVERY_SERVER_ADDRESS in the shell cannot move the server away from the client.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "server.address=127.0.0.1",
                "eureka.server.use-read-only-response-cache=false"
        })
abstract class SecuredServerIntegrationTest {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private static final Pattern CSRF_INPUT = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"");
    private static final Pattern SESSION_COOKIE = Pattern.compile("JSESSIONID=([^;]+)");

    @Value("${local.server.port}")
    int port;

    @Autowired(required = false)
    EurekaServerContext serverContext;

    @Autowired(required = false)
    EurekaServerInitializerConfiguration serverInitializer;

    @BeforeEach
    void ensureEurekaServerContext() throws InterruptedException {
        if (serverInitializer != null) {
            long deadline = System.currentTimeMillis() + 10_000;
            while (!serverInitializer.isRunning() && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
        }
        if (serverContext != null) {
            EurekaServerContextHolder.initialize(serverContext);
        }
    }

    @DynamicPropertySource
    static void credentials(DynamicPropertyRegistry registry) {
        TestCredentials.register(registry);
    }

    String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    HttpResponse<String> send(String method, String path, Map<String, String> headers, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl() + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(request::header);
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> get(String path, Map<String, String> headers) throws IOException, InterruptedException {
        return send("GET", path, headers, null);
    }

    static String basic(String username, String password) {
        return "Basic " + Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    /** A fresh session and its CSRF token from the login page. */
    LoginPage openLoginPage() throws IOException, InterruptedException {
        HttpResponse<String> page = get("/login", Map.of());
        assertThat(page.statusCode()).isEqualTo(200);
        return new LoginPage(sessionCookie(page), csrfToken(page));
    }

    /** The CSRF token of a form page (login, logout confirmation). */
    static String csrfToken(HttpResponse<String> page) {
        Matcher csrf = CSRF_INPUT.matcher(page.body());
        assertThat(csrf.find()).as("page carries a CSRF token").isTrue();
        return csrf.group(1);
    }

    /** Submits the login form; the result's Set-Cookie holds the authenticated session. */
    HttpResponse<String> submitLogin(LoginPage page, String username, String password, boolean withCsrfToken)
            throws IOException, InterruptedException {
        String form = "username=" + encode(username) + "&password=" + encode(password)
                + (withCsrfToken ? "&_csrf=" + encode(page.csrfToken()) : "");
        return send("POST", "/login", Map.of(
                "Content-Type", "application/x-www-form-urlencoded",
                "Cookie", "JSESSIONID=" + page.sessionId()), form);
    }

    /** Logs in through the form and returns the Cookie header value of the new session. */
    String loginCookie(String username, String password) throws IOException, InterruptedException {
        HttpResponse<String> response = submitLogin(openLoginPage(), username, password, true);
        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(response.headers().firstValue("Location")).hasValueSatisfying(
                location -> assertThat(location).doesNotContain("error"));
        return "JSESSIONID=" + sessionCookie(response);
    }

    static String sessionCookie(HttpResponse<?> response) {
        String cookies = response.headers().allValues("Set-Cookie").stream().collect(Collectors.joining("; "));
        Matcher matcher = SESSION_COOKIE.matcher(cookies);
        assertThat(matcher.find()).as("response sets a session cookie").isTrue();
        return matcher.group(1);
    }

    static void assertNoCredentials(String text) {
        assertThat(text).doesNotContain(
                TestCredentials.CLIENT_PASSWORD,
                TestCredentials.DASHBOARD_PASSWORD,
                TestCredentials.READER_PASSWORD,
                basic(TestCredentials.CLIENT_USERNAME, TestCredentials.CLIENT_PASSWORD).substring(6),
                basic(TestCredentials.DASHBOARD_USERNAME, TestCredentials.DASHBOARD_PASSWORD).substring(6),
                basic(TestCredentials.READER_USERNAME, TestCredentials.READER_PASSWORD).substring(6));
    }

    static void assertNoCredentials(List<HttpResponse<String>> responses) {
        responses.forEach(response -> {
            assertNoCredentials(response.body());
            assertNoCredentials(response.headers().map().toString());
        });
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    record LoginPage(String sessionId, String csrfToken) {
    }
}
