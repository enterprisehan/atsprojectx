package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.event.ApplicationStatusChangedEvent;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 10B step 2: Offer Service outcomes applied to the pipeline, end to
 * end through the authenticated internal endpoint, against real
 * Testcontainers PostgreSQL. Staff paths are exercised with genuine staff
 * JWTs (auth-service's dev key) to prove offer.accept stays system-only.
 */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class OfferOutcomeTransitionIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = generateRsa();
    private static final String TENANT = "tenant-a";
    private static final int CANDIDATE_ID = 501;
    private static final UUID JOB_ID = UUID.fromString("d9e8141a-2a93-4e3e-8a14-2a6c93055260");
    private static final String DEFAULT_REASON = "Declined by the candidate via the offer review link";

    @DynamicPropertySource
    static void offerServicePublicKey(DynamicPropertyRegistry registry) {
        registry.add("offer-service.jwt.public-key", () -> pem(OFFER_SERVICE_KEYS));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ApplicationEvents events;

    @BeforeEach
    void clean() {
        jdbcTemplate.update("delete from application_status_history");
        jdbcTemplate.update("delete from applications");
    }

    // ================================================================ ACCEPTANCE

    @ParameterizedTest
    @ValueSource(strings = {"SELECTED", "NEGOTIATION"})
    void accepted_movesOfferStageApplicationToOfferAccepted(String from) throws Exception {
        UUID applicationId = save(from);
        UUID eventId = UUID.randomUUID();

        deliver(applicationId, eventId, "ACCEPTED", null)
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.alreadyApplied").value(false))
                .andExpect(jsonPath("$.applicationStatus").value("OFFER_ACCEPTED"));

        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
        Map<String, Object> history = onlyHistoryRow(applicationId);
        assertEquals(from, history.get("from_status"));
        assertEquals("OFFER_ACCEPTED", history.get("to_status"));
        assertEquals("offer.accept", history.get("action"));
        assertNull(history.get("actor_user_id"));
        assertEquals("candidate", history.get("actor_role"));
        assertEquals(eventId.toString(), history.get("correlation_id"));
        assertNull(history.get("reason"));

        List<ApplicationStatusChangedEvent> changed = events.stream(ApplicationStatusChangedEvent.class).toList();
        assertEquals(1, changed.size());
        ApplicationStatusChangedEvent event = changed.get(0);
        assertEquals(applicationId, event.applicationId());
        assertEquals(TENANT, event.tenantId());
        assertEquals(from, event.fromStatus());
        assertEquals("OFFER_ACCEPTED", event.toStatus());
        assertEquals("offer.accept", event.action());
        assertNull(event.actorUserId());
    }

    // =================================================================== DECLINE

    @ParameterizedTest
    @ValueSource(strings = {"SELECTED", "NEGOTIATION"})
    void declined_movesOfferStageApplicationToOfferDeclined_withTheDefaultReason(String from) throws Exception {
        UUID applicationId = save(from);
        UUID eventId = UUID.randomUUID();

        deliver(applicationId, eventId, "DECLINED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.alreadyApplied").value(false))
                .andExpect(jsonPath("$.applicationStatus").value("OFFER_DECLINED"));

        assertEquals("OFFER_DECLINED", statusOf(applicationId));
        Map<String, Object> history = onlyHistoryRow(applicationId);
        assertEquals(from, history.get("from_status"));
        assertEquals("offer.decline", history.get("action"));
        assertEquals(DEFAULT_REASON, history.get("reason"));
        assertNull(history.get("actor_user_id"));
        assertEquals("candidate", history.get("actor_role"));
        assertEquals(eventId.toString(), history.get("correlation_id"));

        ApplicationStatusChangedEvent event = events.stream(ApplicationStatusChangedEvent.class).findFirst().orElseThrow();
        assertEquals("OFFER_DECLINED", event.toStatus());
        assertEquals("offer.decline", event.action());
        assertNull(event.actorUserId());
    }

    @Test
    void declined_withASuppliedReason_persistsThatReason() throws Exception {
        UUID applicationId = save("SELECTED");

        deliver(applicationId, UUID.randomUUID(), "DECLINED", "Accepted another offer")
                .andExpect(status().isOk());

        assertEquals("Accepted another offer", onlyHistoryRow(applicationId).get("reason"));
    }

    @Test
    void declined_withABlankReason_getsTheDefaultReason() throws Exception {
        UUID applicationId = save("SELECTED");

        deliver(applicationId, UUID.randomUUID(), "DECLINED", "   ").andExpect(status().isOk());

        assertEquals(DEFAULT_REASON, onlyHistoryRow(applicationId).get("reason"));
    }

    // =============================================================== IDEMPOTENCY

    @ParameterizedTest
    @CsvSource({"ACCEPTED, OFFER_ACCEPTED", "DECLINED, OFFER_DECLINED"})
    void sameOutcomeTwice_isOneTransitionAndOneHistoryRow(String outcome, String applicationStatus) throws Exception {
        UUID applicationId = save("SELECTED");
        UUID eventId = UUID.randomUUID();

        deliver(applicationId, eventId, outcome, null).andExpect(jsonPath("$.applied").value(true));
        deliver(applicationId, eventId, outcome, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false))
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.applicationStatus").value(applicationStatus));
        // A redelivery under a new eventId is the same outcome too.
        deliver(applicationId, UUID.randomUUID(), outcome, null)
                .andExpect(jsonPath("$.alreadyApplied").value(true));

        assertEquals(applicationStatus, statusOf(applicationId));
        assertEquals(1, historyCount(applicationId));
        assertEquals(1, events.stream(ApplicationStatusChangedEvent.class).count());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTED", "DECLINED"})
    void concurrentDeliveriesOfTheSameOutcome_produceExactlyOneTransition(String outcome) throws Exception {
        UUID applicationId = save("NEGOTIATION");
        UUID eventId = UUID.randomUUID();
        int threads = 6;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    MvcResult result = deliver(applicationId, eventId, outcome, null).andReturn();
                    return result.getResponse().getStatus() + " " + result.getResponse().getContentAsString();
                }));
            }
            start.countDown();
            List<String> answers = new ArrayList<>();
            for (Future<String> future : futures) {
                answers.add(future.get(60, TimeUnit.SECONDS));
            }

            assertTrue(answers.stream().allMatch(a -> a.startsWith("200 ")), answers::toString);
            assertEquals(1, answers.stream().filter(a -> a.contains("\"applied\":true")).count(), answers::toString);
            assertEquals(threads - 1, answers.stream().filter(a -> a.contains("\"alreadyApplied\":true")).count(),
                    answers::toString);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, historyCount(applicationId));
    }

    // ================================================================= CONFLICTS

    @ParameterizedTest
    @CsvSource({"OFFER_ACCEPTED, DECLINED", "OFFER_DECLINED, ACCEPTED"})
    void oppositeOutcome_is409OutcomeConflict_andNothingChanges(String current, String outcome) throws Exception {
        UUID applicationId = save(current);

        deliver(applicationId, UUID.randomUUID(), outcome, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OUTCOME_CONFLICT"));

        assertEquals(current, statusOf(applicationId));
        assertEquals(0, historyCount(applicationId));
        assertEquals(0, events.stream(ApplicationStatusChangedEvent.class).count());
    }

    @ParameterizedTest
    @CsvSource({
            "OFFER_REJECTED, ACCEPTED", "HOLD, ACCEPTED", "ON_BOARDED, ACCEPTED", "SCREENING, ACCEPTED",
            "OFFER_REJECTED, DECLINED", "HOLD, DECLINED", "L2_SELECTED, DECLINED"
    })
    void applicationNotAtTheOfferStage_is409_andNothingChanges(String current, String outcome) throws Exception {
        UUID applicationId = save(current);

        deliver(applicationId, UUID.randomUUID(), outcome, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_IN_OFFER_STAGE"));

        assertEquals(current, statusOf(applicationId));
        assertEquals(0, historyCount(applicationId));
    }

    @Test
    void acceptedThenDeclined_secondIsAConflict_firstOutcomeStands() throws Exception {
        UUID applicationId = save("SELECTED");

        deliver(applicationId, UUID.randomUUID(), "ACCEPTED", null).andExpect(status().isOk());
        deliver(applicationId, UUID.randomUUID(), "DECLINED", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OUTCOME_CONFLICT"));

        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
        assertEquals(1, historyCount(applicationId));
    }

    // ============================================================ STAFF SECURITY

    @Test
    void staffCannotUseOfferAccept_byActionOrByStatus() throws Exception {
        UUID applicationId = save("SELECTED");

        staffPatch(applicationId, "{\"action\":\"offer.accept\"}").andExpect(status().isBadRequest());
        staffPatch(applicationId, "{\"status\":\"OFFER_ACCEPTED\"}").andExpect(status().isBadRequest());

        assertEquals("SELECTED", statusOf(applicationId));
        assertEquals(0, historyCount(applicationId));
    }

    @Test
    void offerAccept_isNeverOfferedToStaffAsAnAvailableAction() throws Exception {
        UUID applicationId = save("SELECTED");

        mockMvc.perform(get("/api/v1/applications/" + applicationId + "/actions")
                        .header("Authorization", "Bearer " + staffToken()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("offer.decline")))
                .andExpect(content().string(not(containsString("offer.accept"))));
    }

    @Test
    void staffOfferDecline_stillWorks_andStillRequiresAReason() throws Exception {
        UUID applicationId = save("SELECTED");

        staffPatch(applicationId, "{\"action\":\"offer.decline\"}").andExpect(status().isBadRequest());
        staffPatch(applicationId, "{\"action\":\"offer.decline\",\"reason\":\"Candidate withdrew\"}")
                .andExpect(status().isOk());

        assertEquals("OFFER_DECLINED", statusOf(applicationId));
        Map<String, Object> history = onlyHistoryRow(applicationId);
        assertEquals(1, history.get("actor_user_id"));
        assertEquals("HR_MANAGER", history.get("actor_role"));
        assertNull(history.get("correlation_id"));
    }

    @Test
    void staffOfferReject_stillWorks() throws Exception {
        UUID applicationId = save("NEGOTIATION");

        staffPatch(applicationId, "{\"action\":\"offer.reject\",\"reason\":\"Budget withdrawn\"}")
                .andExpect(status().isOk());

        assertEquals("OFFER_REJECTED", statusOf(applicationId));
    }

    // =================================================================== HELPERS

    private ResultActions deliver(UUID applicationId, UUID eventId, String outcome, String reason) throws Exception {
        String eventType = "ACCEPTED".equals(outcome) ? "OfferAccepted" : "OfferDeclined";
        String reasonJson = reason == null ? "null" : "\"" + reason + "\"";
        String body = """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"offerId":"%s",
                 "candidateId":%d,"jobId":"%s","outcome":"%s","reason":%s,
                 "actorType":"CANDIDATE","occurredAt":"2026-10-07T09:00:00+05:30"}"""
                .formatted(eventId, eventType, UUID.randomUUID(), CANDIDATE_ID, JOB_ID, outcome, reasonJson);
        return mockMvc.perform(post("/internal/v1/applications/" + applicationId + "/offer-outcome")
                .header("Authorization", "Bearer " + serviceToken(applicationId, eventId))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions staffPatch(UUID applicationId, String json) throws Exception {
        return mockMvc.perform(patch("/api/v1/applications/" + applicationId + "/status")
                .header("Authorization", "Bearer " + staffToken())
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private UUID save(String status) {
        Application application = new Application();
        application.setTenantId(TENANT);
        application.setCandidateId(CANDIDATE_ID);
        application.setJobId(JOB_ID);
        application.setSource("portal");
        application.setStatus(status);
        return applicationRepository.save(application).getId();
    }

    private String statusOf(UUID applicationId) {
        return jdbcTemplate.queryForObject("select status from applications where id = ?", String.class, applicationId);
    }

    private int historyCount(UUID applicationId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from application_status_history where application_id = ?", Integer.class, applicationId);
    }

    private Map<String, Object> onlyHistoryRow(UUID applicationId) {
        assertEquals(1, historyCount(applicationId));
        return jdbcTemplate.queryForMap("select * from application_status_history where application_id = ?", applicationId);
    }

    private static String serviceToken(UUID applicationId, UUID eventId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("offer-service").audience().add("application-service").and().subject("offer-service")
                .claim("type", "service").claim("scope", "application.offer-outcome:write")
                .claim("tenantId", TENANT).claim("applicationId", applicationId.toString())
                .claim("eventId", eventId.toString()).id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60)))
                .signWith(OFFER_SERVICE_KEYS.getPrivate(), Jwts.SIG.RS256).compact();
    }

    private static String staffToken() throws Exception {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject("1")
                .claim("type", "access")
                .claim("username", "hr.user")
                .claim("userType", "HR_MANAGER")
                .claim("tenantId", TENANT)
                .claim("permissions", List.of("candidate.view", "candidate.move", "offer.manage", "offer.view"))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(600)))
                .signWith(authServicePrivateKey(), Jwts.SIG.RS256)
                .compact();
    }

    private static PrivateKey authServicePrivateKey() throws Exception {
        String pem = Files.readString(Path.of("../auth-service/src/main/resources/keys/private_key.pem"))
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
    }

    private static String pem(KeyPair keys) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(keys.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private static KeyPair generateRsa() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
