package com.handigital.talenthiring.applicationservice.provisioning;

import com.handigital.talenthiring.applicationservice.client.CandidateAccountProvisioningClient;
import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.config.ProvisioningRelayProperties;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent.Status;
import com.handigital.talenthiring.applicationservice.event.ApplicationStatusChangedEvent;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.CandidateAccountProvisioningOutboxRepository;
import com.handigital.talenthiring.applicationservice.service.CandidateAccountProvisioningRelay;
import com.handigital.talenthiring.applicationservice.service.CandidateAccountProvisioningRelay.RunSummary;
import com.handigital.talenthiring.applicationservice.service.ProvisioningOutboxStore;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Durable candidate account provisioning (Candidate Lifecycle Step 4), through
 * the real context and schema. candidate-service and auth-service are one
 * programmable local HTTP server, so every failure mode can be driven and
 * every request inspected. The relay is driven directly (the scheduler is off
 * in tests).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Import(CandidateAccountProvisioningIntegrationTest.TestJwtConfiguration.class)
class CandidateAccountProvisioningIntegrationTest {

    private static final String TENANT = "provisioning-tenant";
    private static final String OTHER_TENANT = "provisioning-other";
    private static final int CANDIDATE = 9001;
    private static final String EMAIL = "asha.provisioned@example.com";
    private static final String NAME = "Asha Provisioned";

    /** What the fake candidate-service / auth-service do next. */
    enum Behaviour { OK, NOT_FOUND, ERROR_500, ERROR_503, SLOW, DROP, CONFLICT_STAFF, CONFLICT_EVENT, CONFLICT_RACE,
        TENANT_MISMATCH, UNAUTHORIZED, INVALID }

    private static final AtomicReference<Behaviour> CANDIDATE_BEHAVIOUR = new AtomicReference<>(Behaviour.OK);
    private static final AtomicReference<Behaviour> AUTH_BEHAVIOUR = new AtomicReference<>(Behaviour.OK);
    private static final List<Map<String, String>> CANDIDATE_CALLS = new CopyOnWriteArrayList<>();
    private static final List<Map<String, String>> AUTH_CALLS = new CopyOnWriteArrayList<>();
    private static final HttpServer FAKE = startFake();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + FAKE.getAddress().getPort();
        registry.add("test-support.downstream-stubs", () -> "true");
        registry.add("candidate-service.base-url", () -> base);
        registry.add("auth-service.base-url", () -> base);
        registry.add("application.account-provisioning.read-timeout", () -> "1s");
        registry.add("application.account-provisioning.connect-timeout", () -> "1s");
        registry.add("application.account-provisioning.relay.max-attempts", () -> "4");
    }

    @AfterAll
    static void stopFake() {
        FAKE.stop(0);
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ApplicationRepository applicationRepository;
    @Autowired private CandidateAccountProvisioningOutboxRepository outboxRepository;
    @Autowired private CandidateAccountProvisioningRelay relay;
    @Autowired private ProvisioningOutboxStore store;
    @Autowired private ProvisioningRelayProperties properties;
    @Autowired private ApplicationEventPublisher events;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;
    @Autowired @Qualifier("provisioningCandidateServiceRestClient") private RestClient candidateRestClient;
    @Autowired @Qualifier("provisioningAuthServiceRestClient") private RestClient authRestClient;
    @Autowired private com.handigital.talenthiring.applicationservice.security.ServiceTokenIssuer tokenIssuer;

    @MockitoBean private CandidateServiceClient candidateServiceClient;
    @MockitoBean private JobServiceClient jobServiceClient;

    private final List<UUID> created = new ArrayList<>();

    @BeforeEach
    void reset() {
        CANDIDATE_BEHAVIOUR.set(Behaviour.OK);
        AUTH_BEHAVIOUR.set(Behaviour.OK);
        CANDIDATE_CALLS.clear();
        AUTH_CALLS.clear();
        jdbc.update("delete from candidate_account_provisioning_outbox");
    }

    @AfterEach
    void cleanUp() {
        applicationRepository.deleteAllById(created);
        created.clear();
    }

    // ============================================================ outbox write

    @Test
    void screeningSelect_queuesExactlyOneEvent_withIdentifiersOnly() throws Exception {
        Application application = application(TENANT, "SCREENING");

        mockMvc.perform(patch("/api/v1/applications/{id}/status", application.getId())
                        .header("Authorization", "Bearer " + staffToken(TENANT, List.of("candidate.screen", "candidate.view")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"screening.select\"}"))
                .andExpect(status().isOk());

        List<Map<String, Object>> rows = jdbc.queryForList(
                "select * from candidate_account_provisioning_outbox where application_id = ?", application.getId());
        assertEquals(1, rows.size());
        Map<String, Object> row = rows.getFirst();
        assertEquals("PENDING", row.get("status"));
        assertEquals(CANDIDATE, row.get("candidate_id"));
        assertEquals(TENANT, row.get("tenant_id"));
        assertEquals("SCREENING_SELECTED", row.get("trigger_status"));
        assertEquals(0, row.get("attempts"));
        assertFalse(row.toString().contains("@"), "no email may be stored: " + row);
        // Nothing was sent during the recruiter's request.
        assertTrue(AUTH_CALLS.isEmpty());
        assertTrue(CANDIDATE_CALLS.isEmpty());
    }

    @Test
    void reTrigger_doesNotQueueASecondEvent_butReArmsAFailedOne() {
        Application application = application(TENANT, "SCREENING");
        fire(application, "SCREENING_SELECTED");
        fire(application, "SELECTED");
        assertEquals(1, count(application));
        UUID eventId = event(application).getId();

        jdbc.update("update candidate_account_provisioning_outbox set status = 'FAILED', attempts = 5, "
                + "last_error = 'x' where id = ?", eventId);
        fire(application, "SELECTED");

        CandidateAccountProvisioningEvent rearmed = event(application);
        assertEquals(1, count(application));
        assertEquals(eventId, rearmed.getId(), "the same event identity is kept");
        assertEquals(Status.PENDING, rearmed.getStatus());
        assertEquals(0, rearmed.getAttempts());
        assertNull(rearmed.getLastError());
    }

    @Test
    void nonQualifyingStatuses_queueNothing() {
        Application application = application(TENANT, "SCREENING");
        for (String status : List.of("SCREEN_REJECTED", "HIRING_MANAGER_REVIEW", "L1_SCHEDULE", "NEGOTIATION", "JD_SHARED")) {
            fire(application, status);
        }
        assertEquals(0, count(application));
    }

    @Test
    void rolledBackStatusChange_leavesNoEvent() {
        Application application = application(TENANT, "SCREENING");
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            events.publishEvent(new ApplicationStatusChangedEvent(application.getId(), TENANT, "SCREENING",
                    "SCREENING_SELECTED", "screening.select", 1));
            status.setRollbackOnly();
        });
        assertEquals(0, count(application));
    }

    @Test
    void anEventOutsideATransaction_isRefused_ratherThanWrittenNonAtomically() {
        Application application = application(TENANT, "SCREENING");
        assertThrows(IllegalTransactionStateException.class, () -> events.publishEvent(new ApplicationStatusChangedEvent(
                application.getId(), TENANT, "SCREENING", "SCREENING_SELECTED", "screening.select", 1)));
        assertEquals(0, count(application));
    }

    // ============================================================== delivery

    @Test
    void successfulDelivery_fetchesContactAtSendTime_andMarksDelivered(CapturedOutput output) throws Exception {
        Application application = queued();
        UUID eventId = event(application).getId();

        RunSummary run = relay.runOnce(OffsetDateTime.now());

        assertEquals(1, run.delivered());
        CandidateAccountProvisioningEvent event = event(application);
        assertEquals(Status.DELIVERED, event.getStatus());
        assertEquals("CREATED", event.getOutcome());
        assertEquals(1, event.getAttempts());
        assertNotNull(event.getDeliveredAt());

        // candidate-service: Application Service token, contact scope, the row's tenant.
        assertEquals(1, CANDIDATE_CALLS.size());
        assertEquals("/internal/v1/candidates/" + CANDIDATE + "/account-contact", CANDIDATE_CALLS.getFirst().get("path"));
        Claims candidateToken = parse(CANDIDATE_CALLS.getFirst().get("authorization"));
        assertEquals("candidate-service", candidateToken.getAudience().iterator().next());
        assertEquals("candidate.account-contact:read", candidateToken.get("scope", String.class));
        assertEquals(TENANT, candidateToken.get("tenantId", String.class));

        // auth-service: the current contact, the stable event ID, no tenant in the body.
        assertEquals(1, AUTH_CALLS.size());
        Map<String, String> call = AUTH_CALLS.getFirst();
        assertEquals("/internal/v1/candidate-accounts/provision", call.get("path"));
        assertTrue(call.get("body").contains("\"eventId\":\"" + eventId + "\""));
        assertTrue(call.get("body").contains("\"candidateId\":" + CANDIDATE));
        assertTrue(call.get("body").contains(EMAIL));
        assertFalse(call.get("body").contains("tenant"), "the tenant travels only in the service token");
        Claims authToken = parse(call.get("authorization"));
        assertEquals("application-service", authToken.getIssuer());
        assertEquals("auth-service", authToken.getAudience().iterator().next());
        assertEquals("auth.candidate-accounts:provision", authToken.get("scope", String.class));
        assertEquals(TENANT, authToken.get("tenantId", String.class));
        assertEquals(eventId.toString(), authToken.get("eventId", String.class));

        // Delivered events are never sent again.
        assertEquals(0, relay.runOnce(OffsetDateTime.now()).claimed());
        assertEquals(1, AUTH_CALLS.size());

        assertLogsClean(output);
    }

    @Test
    void authUnavailable_eventIsKeptAndRetriedOnBackoff_thenSucceeds() {
        Application application = queued();
        UUID eventId = event(application).getId();

        AUTH_BEHAVIOUR.set(Behaviour.ERROR_503);
        OffsetDateTime first = OffsetDateTime.now();
        assertEquals(1, relay.runOnce(first).retrying());
        CandidateAccountProvisioningEvent pending = event(application);
        assertEquals(Status.PENDING, pending.getStatus());
        assertEquals(1, pending.getAttempts());
        assertTrue(pending.getLastError().contains("HTTP 503"), pending.getLastError());
        assertFalse(pending.getNextAttemptAt().isBefore(first.plus(properties.backoffAfter(1)).minusSeconds(1)),
                "next attempt follows the first backoff step");

        // Not due yet: nothing is sent.
        assertEquals(0, relay.runOnce(OffsetDateTime.now()).claimed());

        AUTH_BEHAVIOUR.set(Behaviour.OK);
        makeDue(eventId);
        assertEquals(1, relay.runOnce(OffsetDateTime.now()).delivered());
        CandidateAccountProvisioningEvent delivered = event(application);
        assertEquals(Status.DELIVERED, delivered.getStatus());
        assertEquals(2, delivered.getAttempts());
        assertNull(delivered.getLastError());
        // Every attempt carried the same event ID — auth-service's idempotency key.
        assertEquals(2, AUTH_CALLS.stream().filter(c -> c.get("body").contains(eventId.toString())).count());
    }

    @Test
    void transientFailures_areRetried() {
        for (Behaviour transientFailure : List.of(Behaviour.ERROR_500, Behaviour.ERROR_503, Behaviour.SLOW, Behaviour.DROP,
                Behaviour.UNAUTHORIZED, Behaviour.CONFLICT_RACE)) {
            reset();
            Application application = queued();
            AUTH_BEHAVIOUR.set(transientFailure);
            assertEquals(1, relay.runOnce(OffsetDateTime.now()).retrying(), transientFailure.name());
            assertEquals(Status.PENDING, event(application).getStatus(), transientFailure.name());
        }
        // candidate-service down or slow is retried too.
        for (Behaviour candidateDown : List.of(Behaviour.ERROR_503, Behaviour.DROP, Behaviour.SLOW)) {
            reset();
            Application application = queued();
            CANDIDATE_BEHAVIOUR.set(candidateDown);
            assertEquals(1, relay.runOnce(OffsetDateTime.now()).retrying(), "candidate " + candidateDown);
            assertTrue(AUTH_CALLS.isEmpty(), "auth-service must not be called without the contact");
            assertEquals(Status.PENDING, event(application).getStatus());
        }
    }

    @Test
    void timeoutAndConnectionFailure_areRecordedAsRetryable() {
        Application slow = queued();
        AUTH_BEHAVIOUR.set(Behaviour.SLOW);
        relay.runOnce(OffsetDateTime.now());
        assertTrue(event(slow).getLastError().contains("timed out"), event(slow).getLastError());

        reset();
        Application dropped = queued();
        AUTH_BEHAVIOUR.set(Behaviour.DROP);
        relay.runOnce(OffsetDateTime.now());
        assertEquals(Status.PENDING, event(dropped).getStatus());
        assertNotNull(event(dropped).getLastError());
    }

    @Test
    void permanentFailures_failAtOnce_withoutRetrying() {
        Map<Behaviour, String> authPermanent = Map.of(
                Behaviour.CONFLICT_STAFF, "HTTP 409 CONFLICT",
                Behaviour.CONFLICT_EVENT, "HTTP 409 PROVISIONING_EVENT_CONFLICT",
                Behaviour.TENANT_MISMATCH, "HTTP 403 TENANT_MISMATCH",
                Behaviour.INVALID, "HTTP 422");
        for (Map.Entry<Behaviour, String> failure : authPermanent.entrySet()) {
            reset();
            Application application = queued();
            AUTH_BEHAVIOUR.set(failure.getKey());

            assertEquals(1, relay.runOnce(OffsetDateTime.now()).failed(), failure.getKey().name());
            CandidateAccountProvisioningEvent event = event(application);
            assertEquals(Status.FAILED, event.getStatus());
            assertEquals(1, event.getAttempts());
            assertTrue(event.getLastError().contains(failure.getValue()), event.getLastError());

            // Never retried, however often the relay runs.
            makeDue(event.getId());
            relay.runOnce(OffsetDateTime.now());
            assertEquals(1, AUTH_CALLS.size(), failure.getKey() + " was retried");
        }

        // A candidate that does not exist (or is another tenant's) is permanent too.
        reset();
        Application missing = queued();
        CANDIDATE_BEHAVIOUR.set(Behaviour.NOT_FOUND);
        assertEquals(1, relay.runOnce(OffsetDateTime.now()).failed());
        assertEquals(Status.FAILED, event(missing).getStatus());
        assertTrue(event(missing).getLastError().contains("candidate-service contact lookup: HTTP 404"));
        assertTrue(AUTH_CALLS.isEmpty());
    }

    @Test
    void maxAttempts_endsFailed_withASafeReason(CapturedOutput output) {
        Application application = queued();
        AUTH_BEHAVIOUR.set(Behaviour.ERROR_500);

        for (int i = 0; i < properties.maxAttempts(); i++) {
            makeDue(event(application).getId());
            relay.runOnce(OffsetDateTime.now());
        }

        CandidateAccountProvisioningEvent event = event(application);
        assertEquals(Status.FAILED, event.getStatus());
        assertEquals(properties.maxAttempts(), event.getAttempts());
        assertTrue(event.getLastError().startsWith("gave up after " + properties.maxAttempts() + " attempts"),
                event.getLastError());
        // The fake's 500 body echoes the email; none of it may be kept or logged.
        assertFalse(event.getLastError().contains(EMAIL));
        assertTrue(output.getAll().contains("Candidate account provisioning FAILED (needs attention)"));

        // No infinite loop: a FAILED event is never claimed again.
        makeDue(event.getId());
        assertEquals(0, relay.runOnce(OffsetDateTime.now()).claimed());
        assertLogsClean(output);
    }

    @Test
    void pendingEvents_arePickedUpByAFreshRelayInstance() {
        Application application = queued();
        AUTH_BEHAVIOUR.set(Behaviour.ERROR_503);
        relay.runOnce(OffsetDateTime.now());
        assertEquals(Status.PENDING, event(application).getStatus());

        // A new relay — as after a restart, or on another node — built from nothing but the database.
        CandidateAccountProvisioningRelay restarted = new CandidateAccountProvisioningRelay(store,
                new CandidateAccountProvisioningClient(candidateRestClient, authRestClient, tokenIssuer),
                properties, Duration.ofSeconds(1), Duration.ofSeconds(1));
        AUTH_BEHAVIOUR.set(Behaviour.OK);
        makeDue(event(application).getId());

        assertEquals(1, restarted.runOnce(OffsetDateTime.now()).delivered());
        assertEquals(Status.DELIVERED, event(application).getStatus());
    }

    @Test
    void concurrentRelays_deliverEachEventExactlyOnce() throws Exception {
        List<Application> applications = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            applications.add(queued());
        }

        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<RunSummary>> runs = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                runs.add(pool.submit(() -> {
                    start.await();
                    return relay.runOnce(OffsetDateTime.now());
                }));
            }
            start.countDown();
            int delivered = 0;
            for (Future<RunSummary> run : runs) {
                delivered += run.get().delivered();
            }
            assertEquals(5, delivered);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(5, AUTH_CALLS.size(), "each event is sent once");
        for (Application application : applications) {
            assertEquals(Status.DELIVERED, event(application).getStatus());
            assertEquals(1, event(application).getAttempts());
        }
    }

    // ======================================================== operator view

    @Test
    void operatorView_showsStatusAndSafeError_tenantScoped_adminOnly() throws Exception {
        Application failed = queued();
        AUTH_BEHAVIOUR.set(Behaviour.CONFLICT_STAFF);
        relay.runOnce(OffsetDateTime.now());
        Application otherTenant = application(OTHER_TENANT, "SCREENING");
        fire(otherTenant, "SCREENING_SELECTED");

        String admin = staffToken(TENANT, List.of("user.manage", "candidate.view"));
        mockMvc.perform(get("/api/v1/applications/account-provisioning").param("status", "FAILED")
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].applicationId").value(failed.getId().toString()))
                .andExpect(jsonPath("$.data[0].candidateId").value(CANDIDATE))
                .andExpect(jsonPath("$.data[0].status").value("FAILED"))
                .andExpect(jsonPath("$.data[0].attempts").value(1))
                .andExpect(jsonPath("$.data[0].lastError").value(org.hamcrest.Matchers.containsString("HTTP 409 CONFLICT")))
                .andExpect(jsonPath("$.data[0].createdAt").exists())
                .andExpect(jsonPath("$.data[0].updatedAt").exists());

        String body = mockMvc.perform(get("/api/v1/applications/{id}/account-provisioning", failed.getId())
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(EMAIL) || body.contains(NAME), "no contact data in the operator view");

        // Another tenant's event is invisible; non-admins are refused.
        mockMvc.perform(get("/api/v1/applications/{id}/account-provisioning", otherTenant.getId())
                        .header("Authorization", "Bearer " + admin))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/applications/account-provisioning")
                        .header("Authorization", "Bearer " + staffToken(TENANT, List.of("candidate.view", "candidate.screen"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/applications/account-provisioning")).andExpect(status().isUnauthorized());
    }

    // ============================================================== helpers

    private Application application(String tenantId, String status) {
        Application application = new Application();
        application.setCandidateId(CANDIDATE);
        application.setTenantId(tenantId);
        application.setJobId(UUID.randomUUID());
        application.setSource("PROVISIONING_TEST");
        application.setStatus(status);
        Application saved = applicationRepository.save(application);
        created.add(saved.getId());
        return saved;
    }

    /** An application whose status change queued a provisioning event. */
    private Application queued() {
        Application application = application(TENANT, "SCREENING");
        fire(application, "SCREENING_SELECTED");
        return application;
    }

    private void fire(Application application, String toStatus) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                events.publishEvent(new ApplicationStatusChangedEvent(application.getId(), application.getTenantId(),
                        "SCREENING", toStatus, null, 1)));
    }

    private CandidateAccountProvisioningEvent event(Application application) {
        return outboxRepository.findByTenantIdAndApplicationId(application.getTenantId(), application.getId()).orElseThrow();
    }

    private int count(Application application) {
        return jdbc.queryForObject("select count(*) from candidate_account_provisioning_outbox where application_id = ?",
                Integer.class, application.getId());
    }

    private void makeDue(UUID eventId) {
        jdbc.update("update candidate_account_provisioning_outbox set next_attempt_at = now() - interval '1 second' "
                + "where id = ?", eventId);
    }

    private static void assertLogsClean(CapturedOutput output) {
        String logs = output.getAll();
        assertFalse(logs.contains(EMAIL), "candidate email logged");
        assertFalse(logs.contains(NAME), "candidate name logged");
        assertFalse(logs.contains("Bearer "), "a bearer token was logged");
        assertFalse(logs.matches("(?s).*eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\..*"), "a JWT was logged");
    }

    private static Claims parse(String authorization) throws Exception {
        return Jwts.parser().verifyWith(applicationServicePublicKey()).build()
                .parseSignedClaims(authorization.substring("Bearer ".length())).getPayload();
    }

    private static PublicKey applicationServicePublicKey() throws Exception {
        try (InputStream in = CandidateAccountProvisioningIntegrationTest.class.getClassLoader()
                .getResourceAsStream("keys/application_service_token_public_key.pem")) {
            String body = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
        }
    }

    private static String staffToken(String tenantId, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject("77")
                .claim("type", "access")
                .claim("username", "admin.user")
                .claim("userType", "SYSTEM_ADMIN")
                .claim("tenantId", tenantId)
                .claim("permissions", permissions)
                .issuedAt(new Date(now))
                .expiration(new Date(now + 300_000))
                .signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    private static HttpServer startFake() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newFixedThreadPool(8));
            server.createContext("/internal/v1/candidates/", exchange -> {
                CANDIDATE_CALLS.add(record(exchange));
                switch (CANDIDATE_BEHAVIOUR.get()) {
                    case OK -> respond(exchange, 200, "{\"candidateId\":" + CANDIDATE + ",\"name\":\"" + NAME
                            + "\",\"email\":\"" + EMAIL + "\"}");
                    case NOT_FOUND -> respond(exchange, 404, "{\"error\":\"CANDIDATE_NOT_FOUND\"}");
                    case SLOW -> { sleep(); respond(exchange, 200, "{}"); }
                    case DROP -> exchange.close();
                    default -> respond(exchange, 503, "{\"error\":\"UNAVAILABLE\"}");
                }
            });
            server.createContext("/internal/v1/candidate-accounts/provision", exchange -> {
                AUTH_CALLS.add(record(exchange));
                switch (AUTH_BEHAVIOUR.get()) {
                    case OK -> respond(exchange, 200,
                            "{\"status\":\"CREATED\",\"userId\":5,\"tokenGenerated\":true,\"replayed\":false}");
                    case ERROR_500 -> respond(exchange, 500, "{\"error\":\"INTERNAL_ERROR\",\"message\":\"" + EMAIL + "\"}");
                    case ERROR_503 -> respond(exchange, 503, "{\"error\":\"UNAVAILABLE\"}");
                    case SLOW -> { sleep(); respond(exchange, 200, "{\"status\":\"CREATED\"}"); }
                    case DROP -> exchange.close();
                    case CONFLICT_STAFF -> respond(exchange, 409, "{\"error\":\"CONFLICT\"}");
                    case CONFLICT_EVENT -> respond(exchange, 409, "{\"error\":\"PROVISIONING_EVENT_CONFLICT\"}");
                    case CONFLICT_RACE -> respond(exchange, 409, "{\"error\":\"DATA_INTEGRITY_VIOLATION\"}");
                    case TENANT_MISMATCH -> respond(exchange, 403, "{\"error\":\"TENANT_MISMATCH\"}");
                    case UNAUTHORIZED -> respond(exchange, 401, "{\"error\":\"AUTH_ERROR\"}");
                    case INVALID -> respond(exchange, 422, "{\"error\":\"VALIDATION_FAILED\"}");
                    default -> respond(exchange, 500, "{}");
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Map<String, String> record(HttpExchange exchange) throws IOException {
        return Map.of("path", exchange.getRequestURI().getPath(),
                "authorization", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")),
                "body", new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep() {
        try {
            Thread.sleep(2_500);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @TestConfiguration
    static class TestJwtConfiguration {

        static final KeyPair KEY_PAIR = generate();

        @Bean
        @Primary
        public PublicKey testJwtPublicKey() {
            return KEY_PAIR.getPublic();
        }

        private static KeyPair generate() {
            try {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                return generator.generateKeyPair();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }
    }
}
