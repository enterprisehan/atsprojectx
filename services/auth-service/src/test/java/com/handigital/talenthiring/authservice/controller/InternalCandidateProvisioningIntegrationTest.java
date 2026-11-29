package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.CandidateActivationOutboxRepository;
import com.handigital.talenthiring.authservice.repository.CandidateActivationTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.service.PermissionService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /internal/v1/candidate-accounts/provision (Candidate Lifecycle Step 4)
 * against the real schema: Application Service tokens only, tenant from the
 * token, and every delivery of one eventId has exactly one effect — one
 * account, one activation token, one activation notification.
 */
@SpringBootTest
class InternalCandidateProvisioningIntegrationTest {

    private static final String TENANT = "internal-prov-a";
    private static final String OTHER_TENANT = "internal-prov-b";
    private static final String PATH = InternalCandidateAccountController.PROVISION_PATH;
    private static final KeyPair APPLICATION_KEYS = rsa();
    private static final KeyPair NOTIFICATION_KEYS = rsa();
    private static final KeyPair FOREIGN_KEYS = rsa();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("application-service.service-token.public-key", () -> pem(APPLICATION_KEYS));
        registry.add("notification-service.jwt.public-key", () -> pem(NOTIFICATION_KEYS));
        registry.add("auth.notification-outbox.relay.enabled", () -> "false");
    }

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private CandidateActivationTokenRepository tokenRepository;
    @Autowired private CandidateActivationOutboxRepository outboxRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private PermissionService permissionService;
    @Autowired private JdbcTemplate jdbc;

    private final JsonMapper json = JsonMapper.builder().build();
    private final List<String> createdUsernames = new ArrayList<>();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void tearDown() {
        for (String username : createdUsernames) {
            userRepository.findByUsername(username).ifPresent(userRepository::delete);
        }
        createdUsernames.clear();
    }

    // ------------------------------------------------------------ idempotency

    @Test
    void sameEventDeliveredAgain_replaysTheOutcome_withoutASecondTokenOrNotification() throws Exception {
        String email = unique("replay");
        UUID eventId = UUID.randomUUID();

        provision(eventId, 801, email, TENANT).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.replayed").value(false))
                .andExpect(jsonPath("$.tokenGenerated").value(true));
        User account = userRepository.findByUsername(email).orElseThrow();

        for (int i = 0; i < 3; i++) {
            provision(eventId, 801, email, TENANT).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CREATED"))
                    .andExpect(jsonPath("$.userId").value(account.getId()))
                    .andExpect(jsonPath("$.replayed").value(true))
                    .andExpect(jsonPath("$.tokenGenerated").value(false));
        }

        assertEquals(1, tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(account.getId(), TENANT).size());
        assertEquals(1, outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId()).size());
        assertEquals(801, userRepository.findById(account.getId()).orElseThrow().getCandidateId());
    }

    @Test
    void replayStaysIdempotentEvenAfterTheTokenExpires() throws Exception {
        String email = unique("expired");
        UUID eventId = UUID.randomUUID();
        provision(eventId, 802, email, TENANT).andExpect(status().isOk());
        User account = userRepository.findByUsername(email).orElseThrow();
        jdbc.update("update candidate_activation_tokens set expires_at = now() - interval '1 minute' where user_id = ?",
                account.getId());

        // Re-running provisioning would issue a new token; replaying the event must not.
        provision(eventId, 802, email, TENANT).andExpect(status().isOk()).andExpect(jsonPath("$.replayed").value(true));
        assertEquals(1, tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(account.getId(), TENANT).size());
        assertEquals(1, outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId()).size());
    }

    @Test
    void newEventForAnAlreadyProvisionedCandidate_isIdempotentByState() throws Exception {
        String email = unique("second-event");
        provision(UUID.randomUUID(), 803, email, TENANT).andExpect(status().isOk());
        provision(UUID.randomUUID(), 803, email, TENANT).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_ACTIVATION"))
                .andExpect(jsonPath("$.tokenGenerated").value(false));

        User account = userRepository.findByUsername(email).orElseThrow();
        assertEquals(1, outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId()).size());
    }

    @Test
    void eventIdReusedForADifferentCandidate_isAPermanentConflict() throws Exception {
        UUID eventId = UUID.randomUUID();
        provision(eventId, 804, unique("first"), TENANT).andExpect(status().isOk());

        String other = unique("other");
        provision(eventId, 805, other, TENANT).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("PROVISIONING_EVENT_CONFLICT"));
        assertTrue(userRepository.findByUsername(other).isEmpty());
    }

    @Test
    void concurrentDeliveriesOfOneEvent_haveExactlyOneEffect() throws Exception {
        String email = unique("race-event");
        UUID eventId = UUID.randomUUID();
        List<Integer> statuses = race(8, () -> provisionStatus(eventId, 806, email, TENANT));

        assertTrue(statuses.stream().allMatch(s -> s == 200), statuses.toString());
        User account = userRepository.findByUsername(email).orElseThrow();
        assertEquals(1, tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(account.getId(), TENANT).size());
        assertEquals(1, outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId()).size());
        assertEquals(1, jdbc.queryForObject("select count(*) from candidate_provisioning_events where event_id = ?",
                Integer.class, eventId));
    }

    @Test
    void concurrentEventsForOneNewCandidate_createOneAccount() throws Exception {
        String email = unique("race-candidate");
        List<Integer> statuses = race(6, () -> provisionStatus(UUID.randomUUID(), 807, email, TENANT));

        assertTrue(statuses.stream().allMatch(s -> s == 200), "no spurious conflict: " + statuses);
        User account = userRepository.findByUsername(email).orElseThrow();
        assertEquals(1, outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT, account.getId()).size());
    }

    // --------------------------------------------------- permanent failures

    @Test
    void staffAccountConflict_isPermanent_andNothingIsRecorded() throws Exception {
        User staff = createStaff(unique("staff"));
        UUID eventId = UUID.randomUUID();

        provision(eventId, 808, staff.getEmail(), TENANT).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("CONFLICT"));

        assertEquals(0, jdbc.queryForObject("select count(*) from candidate_provisioning_events where event_id = ?",
                Integer.class, eventId), "a failed provisioning must not record the event");
        User after = userRepository.findById(staff.getId()).orElseThrow();
        assertNull(after.getCandidateId());
        assertEquals(staff.getPassword(), after.getPassword());
    }

    @Test
    void invalidRequests_areRejected() throws Exception {
        for (Map<String, Object> body : List.of(
                Map.<String, Object>of("candidateId", 809, "email", "a@example.com", "name", "A"),
                Map.<String, Object>of("eventId", UUID.randomUUID().toString(), "email", "a@example.com", "name", "A"),
                Map.<String, Object>of("eventId", UUID.randomUUID().toString(), "candidateId", 809, "email", "not-an-email", "name", "A"),
                Map.<String, Object>of("eventId", UUID.randomUUID().toString(), "candidateId", -1, "email", "a@example.com", "name", "A"))) {
            int status = mockMvc.perform(post(PATH).header("Authorization", "Bearer " + applicationToken(TENANT))
                            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                    .andReturn().getResponse().getStatus();
            assertTrue(status == 400 || status == 422, "expected a 4xx validation error, got " + status);
        }
    }

    // ---------------------------------------------------------------- tenant

    @Test
    void tenantComesOnlyFromTheServiceToken() throws Exception {
        String email = unique("tenant");
        Map<String, Object> body = new LinkedHashMap<>(body(UUID.randomUUID(), 810, email));
        body.put("tenantId", OTHER_TENANT);
        createdUsernames.add(email);

        mockMvc.perform(post(PATH).header("Authorization", "Bearer " + applicationToken(TENANT))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isOk());

        assertEquals(TENANT, userRepository.findByUsername(email).orElseThrow().getTenantId());
    }

    // -------------------------------------------------------------- security

    @Test
    void onlyApplicationServiceTokensWithTheProvisionScope_canProvision() throws Exception {
        String body = json.writeValueAsString(body(UUID.randomUUID(), 811, unique("sec")));

        mockMvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        User staff = createStaff(unique("staff-caller"));
        String staffJwt = jwtService.generateAccessToken(staff.getId(), staff.getUsername(), "RECRUITER", TENANT,
                permissionService.permissionsFor(TENANT, "RECRUITER"));
        mockMvc.perform(post(PATH).header("Authorization", "Bearer " + staffJwt)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post(PATH).header("Authorization", "Bearer "
                                + sign("application-service", "auth.candidate-accounts:provision", TENANT, FOREIGN_KEYS.getPrivate()))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        // Notification Service's valid token, even claiming the provision scope, is not granted it.
        mockMvc.perform(post(PATH).header("Authorization", "Bearer "
                                + sign("notification-service", "auth.candidate-accounts:provision", TENANT, NOTIFICATION_KEYS.getPrivate()))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        // ...and Application Service's token cannot resolve activation links.
        mockMvc.perform(post(InternalActivationLinkController.RESOLVE_PATH).header("Authorization", "Bearer "
                                + sign("application-service", "auth.candidate-activation-links:resolve", TENANT,
                                APPLICATION_KEYS.getPrivate()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"linkRef\":\"cact-00000000000000000000000000000000\"}"))
                .andExpect(status().isForbidden());

        assertEquals(0, jdbc.queryForObject("select count(*) from users where candidate_id = 811", Integer.class));
    }

    // --------------------------------------------------------------- helpers

    private Map<String, Object> body(UUID eventId, int candidateId, String email) {
        return Map.of("eventId", eventId.toString(), "candidateId", candidateId, "email", email, "name", "Candidate");
    }

    private ResultActions provision(UUID eventId, int candidateId, String email, String tenantId) throws Exception {
        createdUsernames.add(email);
        return mockMvc.perform(post(PATH).header("Authorization", "Bearer " + applicationToken(tenantId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body(eventId, candidateId, email))));
    }

    private int provisionStatus(UUID eventId, int candidateId, String email, String tenantId) throws Exception {
        MvcResult result = provision(eventId, candidateId, email, tenantId).andReturn();
        return result.getResponse().getStatus();
    }

    private static List<Integer> race(int threads, Callable<Integer> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private static String applicationToken(String tenantId) {
        return sign("application-service", "auth.candidate-accounts:provision", tenantId, APPLICATION_KEYS.getPrivate());
    }

    private static String sign(String issuer, String scope, String tenantId, PrivateKey key) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(issuer).subject(issuer)
                .audience().add("auth-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", scope).claim("tenantId", tenantId)
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60)))
                .signWith(key, Jwts.SIG.RS256).compact();
    }

    private User createStaff(String email) {
        User user = new User();
        user.setTenantId(TENANT);
        user.setUsername(email);
        user.setEmail(email);
        user.setName("Staff");
        user.setUserType("RECRUITER");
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

    private static String pem(KeyPair keys) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keys.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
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
}
