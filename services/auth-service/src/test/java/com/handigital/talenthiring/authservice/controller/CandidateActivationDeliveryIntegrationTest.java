package com.handigital.talenthiring.authservice.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.entity.CandidateActivationOutboxEvent;
import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import com.handigital.talenthiring.authservice.entity.NotificationOutboxStatus;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.CandidateActivationOutboxRepository;
import com.handigital.talenthiring.authservice.repository.CandidateActivationTokenRepository;
import com.handigital.talenthiring.authservice.repository.RefreshTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.service.ActivationTokenDeriver;
import com.handigital.talenthiring.authservice.service.CandidateActivationNotificationRelay;
import com.handigital.talenthiring.authservice.service.PermissionService;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Candidate activation email, Auth side, end to end against the real schema:
 *
 *   provision → one durable CANDIDATE_ACTIVATION outbox row (same transaction)
 *   → relay hands it to (a fake) Notification Service with an Auth service token
 *   → Notification Service resolves the opaque reference through Auth's
 *     internal boundary with ITS service token → the activation URL
 *   → the candidate activates with that link → logs in → JWT has candidateId.
 *
 * The fake Notification Service only records what it receives; Notification
 * Service's own handling (intake, rendering, SMTP) is proven in its own suite.
 */
@SpringBootTest
class CandidateActivationDeliveryIntegrationTest {

    private static final String TENANT = "activation-e2e";
    private static final String OTHER_TENANT = "activation-e2e-other";
    private static final String FRONTEND = "https://careers.example.test";
    private static final String RESOLVE = InternalActivationLinkController.RESOLVE_PATH;

    /** Notification Service's key pair, generated per run — no private key on disk. */
    private static final KeyPair NOTIFICATION_KEYS = rsa();
    private static final KeyPair FOREIGN_KEYS = rsa();

    private static final HttpServer FAKE_NOTIFICATION = startFakeNotificationService();
    private static final List<Map<String, String>> RECEIVED = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // The fake is a 127.0.0.1 stub; TestIsolationGuard checks this before any bean is created.
        registry.add("test-support.downstream-stubs", () -> "true");
        registry.add("notification-service.base-url", () -> "http://127.0.0.1:" + FAKE_NOTIFICATION.getAddress().getPort());
        registry.add("notification-service.jwt.public-key", () -> pem(NOTIFICATION_KEYS.getPublic()));
        registry.add("auth.notification-outbox.relay.enabled", () -> "false");
        registry.add("auth.frontend-base-url", () -> FRONTEND);
    }

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private CandidateActivationTokenRepository tokenRepository;
    @Autowired private CandidateActivationOutboxRepository outboxRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private CandidateActivationNotificationRelay relay;
    @Autowired private ActivationTokenDeriver deriver;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private PermissionService permissionService;
    @Autowired private JdbcTemplate jdbc;

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<String> createdUsernames = new ArrayList<>();
    private MockMvc mockMvc;
    private String recruiterToken;
    private ListAppender<ILoggingEvent> logs;
    private Level previousRootLevel;

    @BeforeEach
    void setUp() {
        RECEIVED.clear();
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        User recruiter = createUser(unique("rec"), "RECRUITER", TENANT);
        recruiterToken = jwtService.generateAccessToken(recruiter.getId(), recruiter.getUsername(),
                "RECRUITER", TENANT, permissionService.permissionsFor(TENANT, "RECRUITER"));

        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        previousRootLevel = root.getLevel();
        logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        // The shipped level. (At DEBUG, Spring MVC's own request/response body
        // logging would print any HTTP body, including the transient URL.)
        root.setLevel(Level.INFO);
        ((Logger) LoggerFactory.getLogger("org.springframework.web")).setLevel(Level.INFO);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger("org.springframework.web")).setLevel(null);
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.detachAppender(logs);
        root.setLevel(previousRootLevel);
        for (String username : createdUsernames) {
            userRepository.findByUsername(username).ifPresent(user -> {
                refreshTokenRepository.clearReplacedByReferences(user.getId());
                refreshTokenRepository.deleteByUserId(user.getId());
                userRepository.delete(user); // tokens and outbox rows cascade
            });
        }
        createdUsernames.clear();
    }

    // ------------------------------------------------------------- the flow

    @Test
    void provisionedCandidate_receivesDeliverableLink_activates_andLogsInWithCandidateId() throws Exception {
        String email = unique("asha");
        provision(email, 701, "Asha Rao").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CREATED"));
        User account = userRepository.findByUsername(email).orElseThrow();

        // 1. Durably queued in the provisioning transaction: exactly one row.
        List<CandidateActivationOutboxEvent> queued = outboxRepository
                .findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId());
        assertEquals(1, queued.size());
        CandidateActivationOutboxEvent event = queued.getFirst();
        assertEquals(NotificationOutboxStatus.PENDING, event.getStatus());
        assertEquals(701, event.getCandidateId());

        // 2. The relay hands it to Notification Service with an Auth service token.
        assertEquals(1, relay.runOnce(OffsetDateTime.now()).delivered());
        assertEquals(1, RECEIVED.size());
        Map<String, String> request = RECEIVED.getFirst();
        assertEquals("/internal/v1/notifications", request.get("path"));
        assertEquals(event.getPayload().replaceAll("\\s", ""), request.get("body").replaceAll("\\s", ""));
        Claims serviceToken = Jwts.parser().verifyWith(authServiceTokenPublicKey()).build()
                .parseSignedClaims(request.get("authorization").substring("Bearer ".length())).getPayload();
        assertEquals("auth-service", serviceToken.getIssuer());
        assertEquals("auth-service", serviceToken.getSubject());
        assertTrue(serviceToken.getAudience().contains("notification-service"));
        assertEquals("service", serviceToken.get("type", String.class));
        assertEquals("notification.notifications:write", serviceToken.get("scope", String.class));
        assertEquals(TENANT, serviceToken.get("tenantId", String.class));
        assertEquals(event.getId().toString(), serviceToken.get("eventId", String.class));
        assertEquals(NotificationOutboxStatus.DELIVERED, outboxRepository.findById(event.getId()).orElseThrow().getStatus());
        // A second run sends nothing more.
        assertEquals(0, relay.runOnce(OffsetDateTime.now()).claimed());

        // 3. Notification Service resolves the opaque reference at delivery time.
        String url = resolve(event.getLinkRef(), TENANT).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String link = (String) json.readValue(url, Map.class).get("url");
        assertTrue(link.startsWith(FRONTEND + "/candidate/activate?token="), "unexpected link shape");
        String rawToken = link.substring(link.indexOf("token=") + "token=".length());
        assertEquals(43, rawToken.length());

        // 4. Nothing stored anywhere holds the token or the link.
        assertNoStoredLinkMaterial(rawToken, link);

        // 5. The delivered link activates the account (existing public flow, unchanged).
        mockMvc.perform(post("/api/v1/auth/candidate/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", rawToken,
                                "password", "Candidate-Passw0rd!", "confirmPassword", "Candidate-Passw0rd!"))))
                .andExpect(status().isOk());

        // 6. ...and the candidate logs in with a JWT carrying candidateId.
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("username", email, "password", "Candidate-Passw0rd!"))))
                .andExpect(status().isOk())
                .andReturn();
        Cookie access = login.getResponse().getCookie(CookieService.ACCESS_COOKIE);
        assertNotNull(access);
        Claims claims = jwtService.validateToken(access.getValue(), "access");
        assertEquals(701, claims.get(JwtService.CANDIDATE_ID_CLAIM, Integer.class));
        assertEquals("CANDIDATE", claims.get("userType", String.class));
        assertEquals(TENANT, claims.get("tenantId", String.class));

        // 7. A used token's link no longer resolves.
        resolve(event.getLinkRef(), TENANT).andExpect(status().isNotFound());

        assertLogsClean(rawToken, link);
    }

    @Test
    void expiredTokenRefresh_newEmailWorks_oldReferenceAndTokenAreDead() throws Exception {
        String email = unique("refresh");
        provision(email, 702, "Ravi").andExpect(status().isOk());
        User account = userRepository.findByUsername(email).orElseThrow();
        CandidateActivationToken oldToken = tokenRepository
                .findByUserIdAndTenantIdOrderByCreatedAtDesc(account.getId(), TENANT).getFirst();
        String oldRaw = deriver.rawToken(oldToken.getTokenSeed());
        jdbc.update("update candidate_activation_tokens set expires_at = now() - interval '1 minute' where id = ?",
                oldToken.getId());

        provision(email, 702, "Ravi").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVATION_TOKEN_CREATED"));

        List<CandidateActivationOutboxEvent> events = outboxRepository
                .findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId());
        assertEquals(2, events.size(), "one notification per issued token");
        String oldRef = events.get(0).getLinkRef();
        String newRef = events.get(1).getLinkRef();
        assertEquals(oldToken.getLinkRef(), oldRef);
        assertNotEquals(oldRef, newRef, "the new email must not reuse the old reference");

        // The old email's reference no longer resolves; the old token cannot activate.
        resolve(oldRef, TENANT).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/auth/candidate/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", oldRaw,
                                "password", "Candidate-Passw0rd!", "confirmPassword", "Candidate-Passw0rd!"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("TOKEN_SUPERSEDED"));

        // The new email's link works.
        String link = (String) json.readValue(resolve(newRef, TENANT).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), Map.class).get("url");
        mockMvc.perform(post("/api/v1/auth/candidate/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", link.substring(link.indexOf("token=") + 6),
                                "password", "Candidate-Passw0rd!", "confirmPassword", "Candidate-Passw0rd!"))))
                .andExpect(status().isOk());
    }

    @Test
    void repeatedProvisioning_queuesExactlyOneNotification() throws Exception {
        String email = unique("repeat");
        for (int i = 0; i < 3; i++) {
            provision(email, 703, "Meera").andExpect(status().isOk());
        }
        User account = userRepository.findByUsername(email).orElseThrow();
        assertEquals(1, outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId()).size());
    }

    @Test
    void staffAccount_getsNoActivationNotification() throws Exception {
        User staff = createUser(unique("staff"), "RECRUITER", TENANT);
        provision(staff.getEmail(), 704, "Staff").andExpect(status().isConflict());

        assertTrue(outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, staff.getId()).isEmpty());
        assertTrue(tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(staff.getId(), TENANT).isEmpty());
    }

    @Test
    void refusedNotification_rollsBackAccountAndToken() throws Exception {
        String email = unique("atomic");
        // A name carrying link material can never go into an email: the outbox refuses it,
        // and the account and token created earlier in the same transaction roll back with it.
        provision(email, 705, "Evil https://phish.example").andExpect(status().isBadRequest());

        assertTrue(userRepository.findByUsername(email).isEmpty());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from candidate_activation_outbox where candidate_id = 705", Integer.class));
    }

    // ------------------------------------------------- internal boundary

    @Test
    void resolveBoundary_acceptsOnlyNotificationServiceTokensForTheRightTenant() throws Exception {
        String email = unique("boundary");
        provision(email, 706, "Kiran").andExpect(status().isOk());
        User account = userRepository.findByUsername(email).orElseThrow();
        String linkRef = tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(account.getId(), TENANT)
                .getFirst().getLinkRef();
        String body = json.writeValueAsString(Map.of("linkRef", linkRef));

        // No token, a staff access token, Auth's own service token, a foreign key: 401.
        mockMvc.perform(post(RESOLVE).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(RESOLVE).header("Authorization", "Bearer " + recruiterToken)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(RESOLVE).header("Authorization", "Bearer " + selfIssuedAuthServiceToken())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(RESOLVE).header("Authorization", "Bearer "
                                + notificationToken(TENANT, "auth.candidate-activation-links:resolve", FOREIGN_KEYS.getPrivate()))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        // The activation token itself is never a credential here.
        String raw = deriver.rawToken(tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(account.getId(), TENANT)
                .getFirst().getTokenSeed());
        mockMvc.perform(post(RESOLVE).header("Authorization", "Bearer " + raw)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());

        // Right key, wrong scope: 403.
        mockMvc.perform(post(RESOLVE).header("Authorization", "Bearer "
                                + notificationToken(TENANT, "notification.notifications:write", NOTIFICATION_KEYS.getPrivate()))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        // Right key and scope, other tenant: indistinguishable from unknown.
        resolve(linkRef, OTHER_TENANT).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("LINK_NOT_AVAILABLE"));
        resolve("cact-00000000000000000000000000000000", TENANT).andExpect(status().isNotFound());
        resolve("not-a-reference", TENANT).andExpect(status().isNotFound());

        // Anything else under /internal is closed.
        mockMvc.perform(post("/internal/v1/anything").header("Authorization", "Bearer "
                        + notificationToken(TENANT, "auth.candidate-activation-links:resolve", NOTIFICATION_KEYS.getPrivate())))
                .andExpect(status().isForbidden());

        // The happy path for the right tenant, for contrast.
        resolve(linkRef, TENANT).andExpect(status().isOk());
    }

    // ------------------------------------------------------------- helpers

    @Test
    void revokedActivation_cannotBeResolvedOrUsed_andQueuesNoFurtherNotification() throws Exception {
        String email = unique("revoked");
        provision(email, 702, "Revoked Candidate").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CREATED"));
        User account = userRepository.findByUsername(email).orElseThrow();
        List<CandidateActivationOutboxEvent> queued = outboxRepository
                .findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId());
        assertEquals(1, queued.size());
        CandidateActivationOutboxEvent original = queued.getFirst();
        // The link is resolvable before revocation.
        resolve(original.getLinkRef(), TENANT).andExpect(status().isOk());

        User manager = createUser(unique("mgr"), "MANAGEMENT", TENANT);
        String managerToken = jwtService.generateAccessToken(manager.getId(), manager.getUsername(), "MANAGEMENT",
                TENANT, permissionService.permissionsFor(TENANT, "MANAGEMENT"));
        mockMvc.perform(post("/api/v1/auth/candidate/{userId}/activation/revoke", account.getId())
                        .header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(1));

        // Notification Service can no longer obtain the link.
        resolve(original.getLinkRef(), TENANT)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("LINK_NOT_AVAILABLE"));

        // Nothing new was issued or queued, and nothing was sent by the revocation.
        assertEquals(1, tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(account.getId(), TENANT).size());
        assertEquals(List.of(original.getId()), outboxRepository
                .findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId()).stream()
                .map(CandidateActivationOutboxEvent::getId).toList());
        assertTrue(RECEIVED.isEmpty(), "revocation itself must not contact Notification Service");

        // The relay still only ever hands off the one original event (whose link now resolves to nothing).
        relay.runOnce(OffsetDateTime.now());
        assertTrue(RECEIVED.size() <= 1);
        RECEIVED.forEach(received -> assertTrue(received.get("body").contains(original.getId().toString())));
        assertEquals(0, relay.runOnce(OffsetDateTime.now()).claimed());

        User after = userRepository.findById(account.getId()).orElseThrow();
        assertFalse(after.getVerified(), "the account stays pending");
    }

    private ResultActions provision(String email, int candidateId, String name) throws Exception {
        createdUsernames.add(email);
        return mockMvc.perform(post("/api/v1/auth/candidate/provision")
                .header("Authorization", "Bearer " + recruiterToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of(
                        "candidateId", candidateId, "email", email, "name", name, "tenantId", TENANT))));
    }

    private ResultActions resolve(String linkRef, String tenantId) throws Exception {
        return mockMvc.perform(post(RESOLVE)
                .header("Authorization", "Bearer "
                        + notificationToken(tenantId, "auth.candidate-activation-links:resolve", NOTIFICATION_KEYS.getPrivate()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("linkRef", linkRef))));
    }

    private static String notificationToken(String tenantId, String scope, PrivateKey key) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("notification-service").subject("notification-service")
                .audience().add("auth-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", scope).claim("tenantId", tenantId)
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60)))
                .signWith(key, Jwts.SIG.RS256).compact();
    }

    /** An Auth-issued service token (valid for Notification) must never authenticate at Auth. */
    private String selfIssuedAuthServiceToken() {
        return context.getBean(com.handigital.talenthiring.authservice.security.ServiceTokenIssuer.class)
                .issueNotificationToken(TENANT, UUID.randomUUID());
    }

    private void assertNoStoredLinkMaterial(String rawToken, String link) {
        List<String> stored = new ArrayList<>();
        stored.addAll(jdbc.queryForList("select payload::text from candidate_activation_outbox", String.class));
        stored.addAll(jdbc.queryForList("select coalesce(last_error, '') from candidate_activation_outbox", String.class));
        stored.addAll(jdbc.queryForList(
                "select concat_ws('|', token_hash, token_seed, link_ref) from candidate_activation_tokens", String.class));
        for (String value : stored) {
            assertFalse(value.contains(rawToken), "raw activation token stored");
            assertFalse(value.contains(link), "activation URL stored");
            assertFalse(value.contains("/candidate/activate"), "activation path stored");
        }
    }

    private void assertLogsClean(String rawToken, String link) {
        assertFalse(logs.list.isEmpty());
        for (ILoggingEvent event : logs.list) {
            String line = event.getFormattedMessage();
            assertFalse(line.contains(rawToken), "raw token logged: " + line);
            assertFalse(line.contains(rawToken.substring(0, 16)), "token fragment logged: " + line);
            assertFalse(line.contains(link), "activation URL logged: " + line);
            assertFalse(line.contains("activate?token="), "activation URL logged: " + line);
            assertFalse(line.contains("Candidate-Passw0rd!"), "password logged: " + line);
        }
    }

    private User createUser(String email, String userType, String tenantId) {
        User user = new User();
        user.setTenantId(tenantId);
        user.setUsername(email);
        user.setEmail(email);
        user.setName("Existing " + userType);
        user.setUserType(userType);
        user.setPassword(passwordEncoder.encode("Original-Passw0rd!"));
        user.setActive(true);
        user.setVerified(true);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        createdUsernames.add(email);
        return userRepository.save(user);
    }

    private static String unique(String base) {
        return base + System.nanoTime() + "@example.com";
    }

    private static PublicKey authServiceTokenPublicKey() throws Exception {
        try (InputStream in = CandidateActivationDeliveryIntegrationTest.class.getClassLoader()
                .getResourceAsStream("keys/auth_service_token_public_key.pem")) {
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
        }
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

    /** Records each request and answers like Notification Service's intake (202). */
    private static HttpServer startFakeNotificationService() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                RECEIVED.add(Map.of(
                        "path", exchange.getRequestURI().getPath(),
                        "authorization", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")),
                        "body", body));
                byte[] response = ("{\"notificationId\":\"" + UUID.randomUUID() + "\",\"status\":\"ACCEPTED\"}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(202, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
            return server;
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
