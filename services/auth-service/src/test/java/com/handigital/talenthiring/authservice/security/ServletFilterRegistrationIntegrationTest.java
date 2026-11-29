package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.controller.InternalActivationLinkController;
import com.handigital.talenthiring.authservice.controller.InternalCandidateAccountController;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.service.PermissionService;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression test for the servlet-filter registration of Auth's security
 * filters, through the REAL embedded Tomcat (RANDOM_PORT) — the full servlet
 * filter chain, not MockMvc's security-chain-only setup, which is exactly what
 * hid the bug.
 *
 * RateLimitFilter, CsrfFilter and JwtAuthenticationFilter are @Component beans
 * that belong only inside the /api security chain. If Spring Boot also registers
 * them as plain servlet filters, JwtAuthenticationFilter runs after the
 * /internal/** chain, rejects the (valid) service token as an access token and
 * clears the security context: the controller then sees no ServicePrincipal and
 * answers 401 although the token was accepted.
 *
 * Key material is generated per run; only public keys reach configuration, and
 * no token is ever printed (assertion messages carry status and error code only).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ServletFilterRegistrationIntegrationTest {

    private static final String TENANT = "servlet-filter-it";
    private static final KeyPair NOTIFICATION_KEYS = rsa();
    private static final KeyPair APPLICATION_KEYS = rsa();
    private static final KeyPair FOREIGN_KEYS = rsa();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("notification-service.jwt.public-key", () -> pem(NOTIFICATION_KEYS.getPublic()));
        registry.add("application-service.service-token.public-key", () -> pem(APPLICATION_KEYS.getPublic()));
        registry.add("auth.notification-outbox.relay.enabled", () -> "false");
    }

    @LocalServerPort private int port;
    @Autowired private ApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private PermissionService permissionService;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<String> createdUsernames = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        createdUsernames.forEach(username -> userRepository.findByUsername(username).ifPresent(userRepository::delete));
    }

    // ------------------------------------------------------------ registration

    @Test
    void securityFiltersAreNotRegisteredAsPlainServletFilters() {
        for (Class<? extends Filter> filter : List.of(RateLimitFilter.class, CsrfFilter.class, JwtAuthenticationFilter.class)) {
            List<FilterRegistrationBean<?>> registrations = context.getBeansOfType(FilterRegistrationBean.class).values()
                    .stream().<FilterRegistrationBean<?>>map(registration -> registration)
                    .filter(registration -> filter.isInstance(registration.getFilter()))
                    .toList();
            assertEquals(1, registrations.size(), filter.getSimpleName() + " registration");
            assertFalse(registrations.getFirst().isEnabled(),
                    filter.getSimpleName() + " must run only inside the security chain");
        }
    }

    // ---------------------------------------------------- /internal/** (Tomcat)

    @Test
    void verifiedNotificationServiceToken_reachesTheResolveController() throws Exception {
        HttpResponse<String> response = post(InternalActivationLinkController.RESOLVE_PATH,
                notificationToken(NOTIFICATION_KEYS.getPrivate()),
                "{\"linkRef\":\"cact-00000000000000000000000000000000\"}");

        // 404 LINK_NOT_AVAILABLE is written by the controller itself, which first
        // refuses a missing ServicePrincipal with 401 — so this proves the principal arrived.
        assertEquals(404, response.statusCode(), summary(response));
        assertTrue(response.body().contains("\"LINK_NOT_AVAILABLE\""), summary(response));
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"));
    }

    @Test
    void verifiedApplicationServiceToken_reachesTheProvisionController_withItsTenant() throws Exception {
        String email = unique("candidate");
        createdUsernames.add(email);

        HttpResponse<String> response = post(InternalCandidateAccountController.PROVISION_PATH,
                applicationToken(APPLICATION_KEYS.getPrivate()),
                "{\"eventId\":\"" + UUID.randomUUID() + "\",\"candidateId\":" + (900_000 + (System.nanoTime() % 99_999))
                        + ",\"email\":\"" + email + "\",\"name\":\"Filter Check\"}");

        assertEquals(200, response.statusCode(), summary(response));
        assertTrue(response.body().contains("\"CREATED\""), summary(response));
        // The tenant comes only from the ServicePrincipal the controller received.
        User created = userRepository.findByUsername(email).orElseThrow();
        assertEquals(TENANT, created.getTenantId());
        assertEquals("CANDIDATE", created.getUserType());
    }

    @Test
    void internalEndpoints_stillRefuseMissingOrForeignTokens() throws Exception {
        String body = "{\"linkRef\":\"cact-00000000000000000000000000000000\"}";

        HttpResponse<String> missing = post(InternalActivationLinkController.RESOLVE_PATH, null, body);
        assertEquals(401, missing.statusCode(), summary(missing));

        HttpResponse<String> foreign = post(InternalActivationLinkController.RESOLVE_PATH,
                notificationToken(FOREIGN_KEYS.getPrivate()), body);
        assertEquals(401, foreign.statusCode(), summary(foreign));

        // A valid token for the other internal endpoint has the wrong scope here.
        HttpResponse<String> wrongScope = post(InternalActivationLinkController.RESOLVE_PATH,
                applicationToken(APPLICATION_KEYS.getPrivate()), body);
        assertEquals(403, wrongScope.statusCode(), summary(wrongScope));
    }

    // ------------------------------------------------------------ /api (Tomcat)

    @Test
    void apiChain_stillAuthenticatesAccessTokensThroughJwtAuthenticationFilter() throws Exception {
        String email = unique("recruiter");
        createdUsernames.add(email);
        User recruiter = saveStaffUser(email);
        String accessToken = jwtService.generateAccessToken(recruiter.getId(), recruiter.getUsername(),
                "RECRUITER", TENANT, permissionService.permissionsFor(TENANT, "RECRUITER"));

        HttpResponse<String> withToken = get("/api/v1/users/me", accessToken);
        assertEquals(200, withToken.statusCode(), summary(withToken));
        assertTrue(withToken.body().contains(email));

        HttpResponse<String> withoutToken = get("/api/v1/users/me", null);
        assertEquals(401, withoutToken.statusCode(), summary(withoutToken));
    }

    // ----------------------------------------------------------------- helpers

    private HttpResponse<String> post(String path, String bearer, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String bearer) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Status and error code only — never the request token. */
    private static String summary(HttpResponse<String> response) {
        java.util.regex.Matcher error = java.util.regex.Pattern.compile("\"error\":\"([A-Z_]+)\"").matcher(response.body());
        return "HTTP " + response.statusCode() + (error.find() ? " " + error.group(1) : "");
    }

    private static String notificationToken(PrivateKey key) {
        return serviceToken("notification-service", "auth.candidate-activation-links:resolve", Map.of(), key);
    }

    private static String applicationToken(PrivateKey key) {
        return serviceToken("application-service", "auth.candidate-accounts:provision",
                Map.of("eventId", UUID.randomUUID().toString()), key);
    }

    private static String serviceToken(String issuer, String scope, Map<String, Object> extraClaims, PrivateKey key) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(issuer).subject(issuer)
                .audience().add("auth-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", scope).claim("tenantId", TENANT)
                .claims(extraClaims)
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60)))
                .signWith(key, Jwts.SIG.RS256).compact();
    }

    private User saveStaffUser(String email) {
        User user = new User();
        user.setTenantId(TENANT);
        user.setUsername(email);
        user.setEmail(email);
        user.setName("Filter Check Recruiter");
        user.setUserType("RECRUITER");
        user.setPassword(passwordEncoder.encode("Original-Passw0rd!"));
        user.setActive(true);
        user.setVerified(true);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        return userRepository.save(user);
    }

    private static String unique(String base) {
        return base + System.nanoTime() + "@example.com";
    }

    private static KeyPair rsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String pem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }
}
