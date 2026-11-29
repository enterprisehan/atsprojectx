package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.Action;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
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
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Batch 3: Offer Service's rate-card milestones applied to the pipeline through
 * the authenticated internal hiring-outcome endpoint, against real
 * Testcontainers PostgreSQL. Staff paths use genuine staff JWTs to prove both
 * milestones stay system-only.
 */
@SpringBootTest
@AutoConfigureMockMvc
class HiringOutcomeIntegrationTest {

    private static final KeyPair OFFER_SERVICE_KEYS = generateRsa();
    private static final String TENANT = "tenant-a";
    private static final String OTHER_TENANT = "tenant-b";
    private static final int CANDIDATE_ID = 501;
    private static final UUID JOB_ID = UUID.fromString("d9e8141a-2a93-4e3e-8a14-2a6c93055260");
    private static final String HIRING_SCOPE = "application.hiring-outcome:write";
    private static final String OFFER_SCOPE = "application.offer-outcome:write";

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

    @BeforeEach
    void clean() {
        jdbcTemplate.update("delete from application_status_history");
        jdbcTemplate.update("delete from applications");
    }

    // ================================================================= RULES

    @Test
    void bothMilestonesAreSystemRulesOnly() {
        assertEquals(ApplicationStatus.RATE_CARD_SENT, ApplicationStatusTransition
                .findSystemRule(ApplicationStatus.OFFER_ACCEPTED, Action.RATE_CARD_SEND).orElseThrow().to());
        assertEquals(ApplicationStatus.RATE_CARD_ACCEPTED, ApplicationStatusTransition
                .findSystemRule(ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_ACCEPT).orElseThrow().to());
        for (ApplicationStatus offerStage : List.of(ApplicationStatus.SELECTED, ApplicationStatus.NEGOTIATION)) {
            assertEquals(ApplicationStatus.RATE_CARD_SENT, ApplicationStatusTransition
                    .findSystemRule(offerStage, Action.RATE_CARD_SEND).orElseThrow().to());
            assertTrue(ApplicationStatusTransition.find(offerStage, Action.RATE_CARD_SEND).isEmpty());
            assertFalse(ApplicationStatusTransition.isAllowed(offerStage, ApplicationStatus.RATE_CARD_SENT));
        }

        assertTrue(ApplicationStatusTransition.find(ApplicationStatus.OFFER_ACCEPTED, Action.RATE_CARD_SEND).isEmpty());
        assertTrue(ApplicationStatusTransition.find(ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_ACCEPT).isEmpty());
        assertFalse(ApplicationStatusTransition.isAllowed(ApplicationStatus.OFFER_ACCEPTED, ApplicationStatus.RATE_CARD_SENT));
        assertFalse(ApplicationStatusTransition.isAllowed(ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED));
    }

    // ============================================================ TRANSITIONS

    @Test
    void sent_movesOfferAcceptedToRateCardSent_attributedToStaff() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");
        UUID eventId = UUID.randomUUID();

        deliver(applicationId, eventId, "RateCardSent", "STAFF")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.alreadyApplied").value(false))
                .andExpect(jsonPath("$.applicationStatus").value("RATE_CARD_SENT"));

        assertEquals("RATE_CARD_SENT", statusOf(applicationId));
        Map<String, Object> history = onlyHistoryRow(applicationId);
        assertEquals("OFFER_ACCEPTED", history.get("from_status"));
        assertEquals("RATE_CARD_SENT", history.get("to_status"));
        assertEquals("ratecard.send", history.get("action"));
        assertNull(history.get("actor_user_id"));
        assertEquals("staff", history.get("actor_role"));
        assertEquals(eventId.toString(), history.get("correlation_id"));
    }

    @Test
    void accepted_movesRateCardSentToRateCardAccepted_attributedToTheCandidate() throws Exception {
        UUID applicationId = save("RATE_CARD_SENT");
        UUID eventId = UUID.randomUUID();

        deliver(applicationId, eventId, "RateCardAccepted", "CANDIDATE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.applicationStatus").value("RATE_CARD_ACCEPTED"));

        Map<String, Object> history = onlyHistoryRow(applicationId);
        assertEquals("ratecard.accept", history.get("action"));
        assertEquals("candidate", history.get("actor_role"));
        assertEquals(eventId.toString(), history.get("correlation_id"));
    }

    @Test
    void fullPath_offerAcceptedToRateCardAccepted() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");

        deliver(applicationId, UUID.randomUUID(), "RateCardSent", "STAFF").andExpect(status().isOk());
        deliver(applicationId, UUID.randomUUID(), "RateCardAccepted", "CANDIDATE").andExpect(status().isOk());

        assertEquals("RATE_CARD_ACCEPTED", statusOf(applicationId));
        assertEquals(2, historyCount(applicationId));
    }

    // ============================================================ IDEMPOTENCY

    @Test
    void replayOfTheSameEvent_isAlreadyApplied_withoutASecondHistoryRow() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");
        UUID eventId = UUID.randomUUID();

        deliver(applicationId, eventId, "RateCardSent", "STAFF").andExpect(jsonPath("$.applied").value(true));
        deliver(applicationId, eventId, "RateCardSent", "STAFF")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false))
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.applicationStatus").value("RATE_CARD_SENT"));

        assertEquals(1, historyCount(applicationId));
    }

    @Test
    void anotherSendWhileAlreadySent_isAlreadyApplied() throws Exception {
        UUID applicationId = save("RATE_CARD_SENT");

        deliver(applicationId, UUID.randomUUID(), "RateCardSent", "STAFF")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyApplied").value(true));

        assertEquals(0, historyCount(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RATE_CARD_ACCEPTED", "ON_BOARDED", "MOVED_TO_HRMS"})
    void lateSend_afterTheAcceptance_is200AlreadyApplied_andNeverMovesBackwards(String current) throws Exception {
        UUID applicationId = save(current);

        deliver(applicationId, UUID.randomUUID(), "RateCardSent", "STAFF")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.applicationStatus").value(current));

        assertEquals(current, statusOf(applicationId));
        assertEquals(0, historyCount(applicationId));
    }

    @Test
    void acceptanceBeforeItsSend_is409RateCardNotSent_andNothingChanges() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");

        deliver(applicationId, UUID.randomUUID(), "RateCardAccepted", "CANDIDATE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RATE_CARD_NOT_SENT"));

        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
        assertEquals(0, historyCount(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECTED", "NEGOTIATION"})
    void freelancerCard_withoutAnOffer_movesAnOfferStageApplicationToRateCardSent(String current) throws Exception {
        UUID applicationId = save(current);
        UUID eventId = UUID.randomUUID();

        postOutcome(applicationId, serviceToken(TENANT, applicationId, eventId, HIRING_SCOPE),
                body(eventId, "RateCardSent", "STAFF", CANDIDATE_ID, JOB_ID).replaceFirst(
                        "\"offerId\":\"[0-9a-f-]+\"", "\"offerId\":null"))
                .andExpect(status().isOk());
        assertEquals("RATE_CARD_SENT", statusOf(applicationId));

        deliver(applicationId, UUID.randomUUID(), "RateCardAccepted", "CANDIDATE").andExpect(status().isOk());
        assertEquals("RATE_CARD_ACCEPTED", statusOf(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SELECTED", "NEGOTIATION"})
    void freelancerAcceptanceBeforeItsSend_is409RateCardNotSent(String current) throws Exception {
        UUID applicationId = save(current);

        deliver(applicationId, UUID.randomUUID(), "RateCardAccepted", "CANDIDATE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RATE_CARD_NOT_SENT"));
        assertEquals(current, statusOf(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OFFER_DECLINED", "SCREENING"})
    void aMilestoneOutsideTheRateCardStage_is409(String current) throws Exception {
        UUID applicationId = save(current);

        deliver(applicationId, UUID.randomUUID(), "RateCardSent", "STAFF")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_IN_RATE_CARD_STAGE"));
        assertEquals(current, statusOf(applicationId));
    }

    @Test
    void anEventIdCannotBeReusedForAnotherEventOrApplication() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");
        UUID otherJob = UUID.randomUUID();
        UUID other = save(TENANT, "OFFER_ACCEPTED", otherJob);
        UUID eventId = UUID.randomUUID();
        deliver(applicationId, eventId, "RateCardSent", "STAFF").andExpect(status().isOk());

        deliver(applicationId, eventId, "RateCardAccepted", "CANDIDATE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("EVENT_ID_CONFLICT"));
        postOutcome(other, serviceToken(TENANT, other, eventId, HIRING_SCOPE),
                body(eventId, "RateCardSent", "STAFF", CANDIDATE_ID, otherJob))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("EVENT_ID_CONFLICT"));

        assertEquals("RATE_CARD_SENT", statusOf(applicationId));
        assertEquals("OFFER_ACCEPTED", statusOf(other));
    }

    // ===================================================== CONCURRENT DELIVERY

    @ParameterizedTest
    @ValueSource(strings = {"RateCardSent", "RateCardAccepted"})
    void simultaneousDuplicatesOfOneEvent_applyExactlyOnce(String eventType) throws Exception {
        boolean accepted = "RateCardAccepted".equals(eventType);
        UUID applicationId = save(accepted ? "RATE_CARD_SENT" : "OFFER_ACCEPTED");
        UUID eventId = UUID.randomUUID();
        String actor = accepted ? "CANDIDATE" : "STAFF";

        List<String> bodies = deliverConcurrently(8, () -> deliver(applicationId, eventId, eventType, actor)
                .andReturn().getResponse());

        assertEquals(1, bodies.stream().filter(b -> b.contains("\"applied\":true")).count(), bodies.toString());
        assertEquals(7, bodies.stream().filter(b -> b.contains("\"alreadyApplied\":true")).count(), bodies.toString());
        assertEquals(accepted ? "RATE_CARD_ACCEPTED" : "RATE_CARD_SENT", statusOf(applicationId));
        assertEquals(1, historyCount(applicationId));
    }

    @Test
    void aSendAndItsAcceptanceRacing_neverRecordAnAcceptanceWithoutItsSend() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID applicationId = save(TENANT, "OFFER_ACCEPTED", UUID.randomUUID());
            UUID sendId = UUID.randomUUID();
            UUID acceptId = UUID.randomUUID();
            UUID jobId = jobOf(applicationId);

            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<Integer> send = pool.submit(() -> {
                    start.await();
                    return postOutcome(applicationId, serviceToken(TENANT, applicationId, sendId, HIRING_SCOPE),
                            body(sendId, "RateCardSent", "STAFF", CANDIDATE_ID, jobId)).andReturn().getResponse().getStatus();
                });
                Future<String> accept = pool.submit(() -> {
                    start.await();
                    return postOutcome(applicationId, serviceToken(TENANT, applicationId, acceptId, HIRING_SCOPE),
                            body(acceptId, "RateCardAccepted", "CANDIDATE", CANDIDATE_ID, jobId))
                            .andReturn().getResponse().getContentAsString();
                });
                start.countDown();
                assertEquals(200, send.get(30, TimeUnit.SECONDS));
                String acceptBody = accept.get(30, TimeUnit.SECONDS);
                if (acceptBody.contains("RATE_CARD_NOT_SENT")) {
                    // The acceptance got there first: refused, and the sender retries it.
                    postOutcome(applicationId, serviceToken(TENANT, applicationId, acceptId, HIRING_SCOPE),
                            body(acceptId, "RateCardAccepted", "CANDIDATE", CANDIDATE_ID, jobId))
                            .andExpect(status().isOk());
                } else {
                    assertTrue(acceptBody.contains("\"applied\":true"), acceptBody);
                }
            } finally {
                pool.shutdownNow();
            }

            assertEquals("RATE_CARD_ACCEPTED", statusOf(applicationId));
            assertEquals(List.of("ratecard.send", "ratecard.accept"), jdbcTemplate.queryForList(
                    "select action from application_status_history where application_id = ? order by created_at",
                    String.class, applicationId));
        }
    }

    private interface Delivery {
        org.springframework.mock.web.MockHttpServletResponse send() throws Exception;
    }

    /** Fires {@code count} identical deliveries at once; returns each response body (all must be 200). */
    private List<String> deliverConcurrently(int count, Delivery delivery) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            List<Future<org.springframework.mock.web.MockHttpServletResponse>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return delivery.send();
                }));
            }
            start.countDown();
            List<String> bodies = new ArrayList<>();
            for (Future<org.springframework.mock.web.MockHttpServletResponse> future : futures) {
                org.springframework.mock.web.MockHttpServletResponse response = future.get(30, TimeUnit.SECONDS);
                assertEquals(200, response.getStatus(), response.getContentAsString());
                bodies.add(response.getContentAsString());
            }
            return bodies;
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID jobOf(UUID applicationId) {
        return jdbcTemplate.queryForObject("select job_id from applications where id = ?", UUID.class, applicationId);
    }

    // ============================================================= VALIDATION

    @Test
    void candidateOrJobMismatch_is409() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");

        UUID eventId = UUID.randomUUID();
        postOutcome(applicationId, serviceToken(TENANT, applicationId, eventId, HIRING_SCOPE),
                body(eventId, "RateCardSent", "STAFF", CANDIDATE_ID + 1, JOB_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("HIRING_OUTCOME_CONFLICT"));

        UUID second = UUID.randomUUID();
        postOutcome(applicationId, serviceToken(TENANT, applicationId, second, HIRING_SCOPE),
                body(second, "RateCardSent", "STAFF", CANDIDATE_ID, UUID.randomUUID()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("HIRING_OUTCOME_CONFLICT"));

        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
    }

    @Test
    void actorMustMatchTheEvent_is400() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");

        deliver(applicationId, UUID.randomUUID(), "RateCardSent", "CANDIDATE").andExpect(status().isBadRequest());
        deliver(applicationId, UUID.randomUUID(), "RateCardSent", "SYSTEM").andExpect(status().isBadRequest());
        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
    }

    @Test
    void anOfferEventTypeIsRefusedHere_is400() throws Exception {
        UUID applicationId = save("SELECTED");

        deliver(applicationId, UUID.randomUUID(), "OfferAccepted", "CANDIDATE").andExpect(status().isBadRequest());
        assertEquals("SELECTED", statusOf(applicationId));
    }

    @Test
    void anotherTenantsApplication_is404() throws Exception {
        UUID foreign = save(OTHER_TENANT, "OFFER_ACCEPTED");

        deliver(foreign, UUID.randomUUID(), "RateCardSent", "STAFF").andExpect(status().isNotFound());
        assertEquals("OFFER_ACCEPTED", statusOf(foreign));
    }

    // =============================================================== SECURITY

    @Test
    void noToken_is401() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");
        UUID eventId = UUID.randomUUID();

        mockMvc.perform(post(path(applicationId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(eventId, "RateCardSent", "STAFF", CANDIDATE_ID, JOB_ID)))
                .andExpect(status().isUnauthorized());
        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {OFFER_SCOPE, "application.hiring-outcome:read", ""})
    void wrongOrMissingScope_is403(String scope) throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");
        UUID eventId = UUID.randomUUID();

        postOutcome(applicationId, serviceToken(TENANT, applicationId, eventId, scope),
                body(eventId, "RateCardSent", "STAFF", CANDIDATE_ID, JOB_ID))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
    }

    @Test
    void aHiringOutcomeToken_cannotReachTheOfferOutcomeEndpoint() throws Exception {
        UUID applicationId = save("SELECTED");
        UUID eventId = UUID.randomUUID();
        String offerBody = """
                {"eventId":"%s","eventType":"OfferAccepted","eventVersion":1,"offerId":"%s",
                 "candidateId":%d,"jobId":"%s","outcome":"ACCEPTED","reason":null,
                 "actorType":"CANDIDATE","occurredAt":"2026-10-30T09:00:00+05:30"}"""
                .formatted(eventId, UUID.randomUUID(), CANDIDATE_ID, JOB_ID);

        mockMvc.perform(post("/internal/v1/applications/" + applicationId + "/offer-outcome")
                        .header("Authorization", "Bearer " + serviceToken(TENANT, applicationId, eventId, HIRING_SCOPE))
                        .contentType(MediaType.APPLICATION_JSON).content(offerBody))
                .andExpect(status().isForbidden());
        assertEquals("SELECTED", statusOf(applicationId));
    }

    @Test
    void tokenBoundToAnotherApplicationOrEvent_is403() throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");
        UUID eventId = UUID.randomUUID();
        String body = body(eventId, "RateCardSent", "STAFF", CANDIDATE_ID, JOB_ID);

        postOutcome(applicationId, serviceToken(TENANT, UUID.randomUUID(), eventId, HIRING_SCOPE), body)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
        postOutcome(applicationId, serviceToken(TENANT, applicationId, UUID.randomUUID(), HIRING_SCOPE), body)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("SERVICE_TOKEN_BINDING_MISMATCH"));
        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
    }

    // ========================================================== STAFF PATHS

    @ParameterizedTest
    @ValueSource(strings = {"RATE_CARD_SENT", "RATE_CARD_ACCEPTED"})
    void staffCannotPatchToARateCardStatus_is400(String target) throws Exception {
        UUID applicationId = save("OFFER_ACCEPTED");

        staffPatch(applicationId, "{\"status\":\"" + target + "\"}").andExpect(status().isBadRequest());
        assertEquals("OFFER_ACCEPTED", statusOf(applicationId));
        assertEquals(0, historyCount(applicationId));
    }

    @Test
    void staffCannotUseTheRateCardActions_is400() throws Exception {
        UUID sent = save("OFFER_ACCEPTED");
        UUID accepted = save(TENANT, "RATE_CARD_SENT", UUID.randomUUID());

        staffPatch(sent, "{\"action\":\"ratecard.send\"}").andExpect(status().isBadRequest());
        staffPatch(accepted, "{\"action\":\"ratecard.accept\"}").andExpect(status().isBadRequest());
        assertEquals("OFFER_ACCEPTED", statusOf(sent));
        assertEquals("RATE_CARD_SENT", statusOf(accepted));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OFFER_ACCEPTED", "RATE_CARD_SENT"})
    void rateCardActionsAreNeverOfferedToStaff(String current) throws Exception {
        UUID applicationId = save(current);

        mockMvc.perform(get("/api/v1/applications/" + applicationId + "/actions")
                        .header("Authorization", "Bearer " + staffToken()))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("ratecard."))));
    }

    // ================================================================ HELPERS

    private ResultActions deliver(UUID applicationId, UUID eventId, String eventType, String actorType)
            throws Exception {
        return postOutcome(applicationId, serviceToken(TENANT, applicationId, eventId, HIRING_SCOPE),
                body(eventId, eventType, actorType, CANDIDATE_ID, JOB_ID));
    }

    private ResultActions postOutcome(UUID applicationId, String token, String body) throws Exception {
        return mockMvc.perform(post(path(applicationId))
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String path(UUID applicationId) {
        return "/internal/v1/applications/" + applicationId + "/hiring-outcome";
    }

    private static String body(UUID eventId, String eventType, String actorType, int candidateId, UUID jobId) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"offerId":"%s","applicationId":null,
                 "rateCardId":"%s","cardVersion":1,"candidateId":%d,"jobId":"%s",
                 "actorType":"%s","occurredAt":"2026-10-30T09:00:00+05:30"}"""
                .formatted(eventId, eventType, UUID.randomUUID(), UUID.randomUUID(), candidateId, jobId, actorType);
    }

    private ResultActions staffPatch(UUID applicationId, String json) throws Exception {
        return mockMvc.perform(patch("/api/v1/applications/" + applicationId + "/status")
                .header("Authorization", "Bearer " + staffToken())
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private UUID save(String status) {
        return save(TENANT, status);
    }

    private UUID save(String tenant, String status) {
        return save(tenant, status, JOB_ID);
    }

    /** One live application per tenant, candidate and job: a second one needs another job. */
    private UUID save(String tenant, String status, UUID jobId) {
        Application application = new Application();
        application.setTenantId(tenant);
        application.setCandidateId(CANDIDATE_ID);
        application.setJobId(jobId);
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

    private static String serviceToken(String tenant, UUID applicationId, UUID eventId, String scope) {
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .issuer("offer-service").audience().add("application-service").and().subject("offer-service")
                .claim("type", "service")
                .claim("tenantId", tenant).claim("applicationId", applicationId.toString())
                .claim("eventId", eventId.toString()).id(UUID.randomUUID().toString())
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60)));
        if (!scope.isEmpty()) {
            builder.claim("scope", scope);
        }
        return builder.signWith(OFFER_SERVICE_KEYS.getPrivate(), Jwts.SIG.RS256).compact();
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
