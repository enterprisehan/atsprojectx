package com.handigital.talenthiring.interviewservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.interviewservice.client.ApplicationPanelOutcomeClient;
import com.handigital.talenthiring.interviewservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import com.handigital.talenthiring.interviewservice.testsupport.ApplicationServiceProcess;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The real relay and client against a really running application-service, each with
 * its own throwaway database. Every scenario starts from a real POST /feedback. Run by
 * local-dev/e2e/run-panel-outcome-e2e.sh; skipped otherwise.
 */
@EnabledIfSystemProperty(named = ApplicationServiceProcess.JAR_PROPERTY, matches = ".+")
@SpringBootTest(properties = {
        "test-support.downstream-stubs=true",
        "application-service.base-url=${test.e2e.application-url}",
        "candidate-service.base-url=${test.e2e.application-url}",
        "auth-service.base-url=${test.e2e.application-url}",
})
@AutoConfigureMockMvc
class PanelOutcomeRelayEndToEndTest {

    private static final String TENANT = "e2e-tenant";
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final int PANELIST = 21;
    private static final int CREATOR = 9;
    private static final String TRUSTED_KEY = OutboxTestKeys.publicPem(OutboxTestKeys.KEYS);
    private static final ApplicationServiceProcess APPLICATION_SERVICE = new ApplicationServiceProcess();

    static {
        System.setProperty("test.e2e.application-url", APPLICATION_SERVICE.baseUrl());
    }

    @DynamicPropertySource
    static void signingKey(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.private-key", OutboxTestKeys::privatePem);
    }

    @AfterAll
    static void stopEverything() throws Exception {
        APPLICATION_SERVICE.stopAll();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private InterviewPanelOutcomeRelay relay;

    @Autowired
    private InterviewOutboxStore store;

    @Autowired
    private ApplicationPanelOutcomeClient client;

    @Autowired
    private JdbcTemplate jdbc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final HttpClient http = HttpClient.newHttpClient();
    private JdbcTemplate applicationDb;
    private final UUID job = UUID.randomUUID();
    private int nextCandidate = 1000;

    private record Pair(Interview interview, UUID applicationId) {
    }

    @BeforeEach
    void setUp() throws Exception {
        APPLICATION_SERVICE.ensureRunning(TRUSTED_KEY, true);
        applicationDb = new JdbcTemplate(new DriverManagerDataSource(APPLICATION_SERVICE.database().getJdbcUrl(),
                APPLICATION_SERVICE.database().getUsername(), APPLICATION_SERVICE.database().getPassword()));
        jdbc.execute("delete from interview_outbox");
        jdbc.execute("delete from interview_feedback");
        jdbc.execute("delete from interview_attendees");
        jdbc.execute("delete from interviews");
    }

    private OffsetDateTime later(int leases) {
        return OffsetDateTime.now(ZoneOffset.UTC).plus(LEASE.multipliedBy(leases)).plusSeconds(1);
    }

    private UUID eventIdOf(Pair pair) {
        return jdbc.queryForObject("select id from interview_outbox where interview_id = ?", UUID.class, pair.interview().getId());
    }

    private String outboxStatus(Pair pair) {
        return jdbc.queryForObject("select status from interview_outbox where interview_id = ?", String.class, pair.interview().getId());
    }

    private void assertOneHistoryRow(Pair pair, UUID expectedCorrelation) {
        Map<String, Object> history = applicationDb.queryForMap("""
                select action, actor_role, correlation_id from application_status_history where application_id = ?
                """, pair.applicationId());
        assertEquals("l1.feedback", history.get("action"));
        if (expectedCorrelation != null) {
            assertEquals("system", history.get("actor_role"));
            assertEquals(expectedCorrelation.toString(), history.get("correlation_id"));
        }
    }

    private String applicationStatus(Pair pair) {
        return applicationDb.queryForObject("select status from applications where id = ?", String.class, pair.applicationId());
    }

    private int historyRows(Pair pair) {
        return applicationDb.queryForObject(
                "select count(*) from application_status_history where application_id = ?", Integer.class, pair.applicationId());
    }

    // --------------------------------------------------------------- scenarios

    @Test
    void normalDelivery_isDelivered_withOneHistoryRow() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");

        assertEquals(1, relay.runOnce(later(0)).delivered());

        assertEquals("DELIVERED", outboxStatus(pair));
        assertEquals("L1_FEEDBACK", applicationStatus(pair));
        assertOneHistoryRow(pair, eventIdOf(pair));
    }

    @Test
    void workerDiesAfterSending_beforeRecording_replayIsDelivered_stillOneRow() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");
        ClaimedOutboxEvent claim = store.claimDue(later(0)).get(0);
        client.deliver(claim); // The application moved. This worker dies before recording it.
        assertEquals("PENDING", outboxStatus(pair));

        assertEquals(1, relay.runOnce(later(2)).delivered());

        assertEquals("DELIVERED", outboxStatus(pair));
        assertOneHistoryRow(pair, eventIdOf(pair));
    }

    @Test
    void userMovedFirst_isAlreadySatisfied_withOneRow() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");
        assertEquals(200, userMoves(pair));
        assertEquals("L1_FEEDBACK", applicationStatus(pair));

        assertEquals(1, relay.runOnce(later(0)).satisfied());

        assertEquals("ALREADY_SATISFIED", outboxStatus(pair));
        assertEquals(1, historyRows(pair));
        assertEquals(0, relay.runOnce(later(5)).claimed());
    }

    @Test
    void lateConfirmationOfThisEvent_upgradesAlreadySatisfiedToDelivered() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");
        ClaimedOutboxEvent stale = store.claimDue(later(0)).get(0);
        applicationDb.update("update applications set status = 'L1_FEEDBACK' where id = ?", pair.applicationId());
        assertEquals(1, relay.runOnce(later(2)).satisfied());
        assertEquals("ALREADY_SATISFIED", outboxStatus(pair));
        // The application returns to a source status, then the worker that overran its lease is heard from.
        applicationDb.update("update applications set status = 'PANEL_RESCHEDULE' where id = ?", pair.applicationId());

        store.record(stale, client.deliver(stale), OffsetDateTime.now(ZoneOffset.UTC));

        assertEquals("DELIVERED", outboxStatus(pair));
        assertOneHistoryRow(pair, eventIdOf(pair));
        assertNotNull(jdbc.queryForObject("select satisfied_at from interview_outbox where interview_id = ?",
                OffsetDateTime.class, pair.interview().getId()));
    }

    @Test
    void applicationServiceStopped_thenRestarted_retriesThenDelivers() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");
        APPLICATION_SERVICE.stop();

        assertEquals(1, relay.runOnce(later(0)).retrying());
        assertEquals("PENDING", outboxStatus(pair));
        assertEquals("L1_SCHEDULE", applicationStatus(pair));

        APPLICATION_SERVICE.ensureRunning(TRUSTED_KEY, true);
        assertEquals(1, relay.runOnce(later(1)).delivered());

        assertOneHistoryRow(pair, eventIdOf(pair));
    }

    @Test
    void wrongKey_retriesOn401_thenDeliversOnceCorrected() throws Exception {
        KeyPair other = OutboxTestKeys.newPair();
        APPLICATION_SERVICE.ensureRunning(OutboxTestKeys.publicPem(other), true);
        Pair pair = feedbackOn("L1_SCHEDULE");

        assertEquals(1, relay.runOnce(later(0)).retrying());
        assertEquals("HTTP 401 AUTH_ERROR", jdbc.queryForObject(
                "select last_error from interview_outbox where interview_id = ?", String.class, pair.interview().getId()));
        assertEquals("L1_SCHEDULE", applicationStatus(pair));

        APPLICATION_SERVICE.ensureRunning(TRUSTED_KEY, true);
        assertEquals(1, relay.runOnce(later(1)).delivered());

        assertOneHistoryRow(pair, eventIdOf(pair));
    }

    @Test
    void applicationOnHold_retriesOn409_thenDeliversOnceResumed() throws Exception {
        Pair pair = feedbackOn("HOLD");

        assertEquals(1, relay.runOnce(later(0)).retrying());
        assertEquals("HTTP 409 APPLICATION_NOT_IN_INTERVIEW_STAGE", jdbc.queryForObject(
                "select last_error from interview_outbox where interview_id = ?", String.class, pair.interview().getId()));

        applicationDb.update("update applications set status = 'L1_SCHEDULE' where id = ?", pair.applicationId());
        assertEquals(1, relay.runOnce(later(1)).delivered());

        assertOneHistoryRow(pair, eventIdOf(pair));
    }

    @Test
    void wrongCandidate_goesFailed_andAManualRetryResendsItUnchanged() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");
        applicationDb.update("update applications set candidate_id = candidate_id + 100000 where id = ?", pair.applicationId());
        UUID eventId = eventIdOf(pair);
        String payload = jdbc.queryForObject("select payload::text from interview_outbox where id = ?", String.class, eventId);

        assertEquals(1, relay.runOnce(later(0)).failed());
        assertEquals("HTTP 409 PANEL_OUTCOME_CONFLICT", jdbc.queryForObject(
                "select last_error from interview_outbox where id = ?", String.class, eventId));

        String creator = TestJwtIssuer.accessToken(CREATOR, "creator", "RECRUITER", TENANT, Set.of("interview.schedule"));
        mockMvc.perform(post("/api/v1/interviews/" + pair.interview().getId() + "/panel-outcome/retry")
                        .header("Authorization", "Bearer " + creator))
                .andExpect(status().isOk());
        assertEquals(1, relay.runOnce(later(1)).failed());

        assertEquals(eventId, eventIdOf(pair));
        assertEquals(payload, jdbc.queryForObject("select payload::text from interview_outbox where id = ?", String.class, eventId));
        assertEquals(0, historyRows(pair));
    }

    @Test
    void twoRelaysRunning_oneHistoryRowForEveryApplication() throws Exception {
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            pairs.add(feedbackOn("L1_SCHEDULE"));
        }
        OffsetDateTime due = later(0);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<Integer>> running = new ArrayList<>();
        for (int r = 0; r < 2; r++) {
            running.add(pool.submit(() -> {
                start.await();
                return relay.runOnce(due).delivered();
            }));
        }
        start.countDown();
        int delivered = 0;
        for (Future<Integer> run : running) {
            delivered += run.get(120, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(pairs.size(), delivered);
        for (Pair pair : pairs) {
            assertEquals("DELIVERED", outboxStatus(pair));
            assertOneHistoryRow(pair, eventIdOf(pair));
        }
    }

    @Test
    void twoWorkersSendingOneEventTogether_oneHistoryRow() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");
        ClaimedOutboxEvent first = store.claimDue(later(0)).get(0);
        ClaimedOutboxEvent second = store.claimDue(later(2)).get(0);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Future<?>> running = new ArrayList<>();
        for (ClaimedOutboxEvent claim : List.of(first, second)) {
            running.add(pool.submit(() -> {
                start.await();
                return store.record(claim, client.deliver(claim), OffsetDateTime.now(ZoneOffset.UTC));
            }));
        }
        start.countDown();
        for (Future<?> run : running) {
            run.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals("DELIVERED", outboxStatus(pair));
        assertOneHistoryRow(pair, eventIdOf(pair));
    }

    @Test
    void flagFalse_aUsersCallGets403_whileTheRelayStillAdvances() throws Exception {
        APPLICATION_SERVICE.ensureRunning(TRUSTED_KEY, false);
        Pair pair = feedbackOn("L1_SCHEDULE");

        assertEquals(403, userMoves(pair));
        assertEquals("L1_SCHEDULE", applicationStatus(pair));

        assertEquals(1, relay.runOnce(later(0)).delivered());

        assertEquals("L1_FEEDBACK", applicationStatus(pair));
        assertOneHistoryRow(pair, eventIdOf(pair));
    }

    @Test
    void repeatedCrashes_stopAtTheLimit_andARetryThenConfirmsTheEarlierDelivery() throws Exception {
        Pair pair = feedbackOn("L1_SCHEDULE");
        UUID eventId = eventIdOf(pair);
        for (int crash = 0; crash < 5; crash++) {
            client.deliver(store.claimDue(later(crash * 2)).get(0)); // Each worker sends, then dies.
        }
        assertEquals(0, store.claimDue(later(10)).size());
        assertEquals("FAILED", outboxStatus(pair));
        assertOneHistoryRow(pair, eventId);

        String creator = TestJwtIssuer.accessToken(CREATOR, "creator", "RECRUITER", TENANT, Set.of("interview.schedule"));
        mockMvc.perform(post("/api/v1/interviews/" + pair.interview().getId() + "/panel-outcome/retry")
                        .header("Authorization", "Bearer " + creator))
                .andExpect(status().isOk());
        assertEquals(1, relay.runOnce(later(11)).delivered());

        assertEquals("DELIVERED", outboxStatus(pair));
        assertOneHistoryRow(pair, eventId);
    }

    // ----------------------------------------------------------------- helpers

    /** Seeds the application in its own database, then submits a real scorecard for it. */
    private Pair feedbackOn(String applicationStatus) throws Exception {
        UUID applicationId = UUID.randomUUID();
        int candidate = nextCandidate++;
        applicationDb.update("""
                insert into applications (id, tenant_id, candidate_id, job_id, source, status)
                values (?, ?, ?, ?, 'portal', ?)
                """, applicationId, TENANT, candidate, job, applicationStatus);
        OffsetDateTime start = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1);
        Interview fresh = new Interview(TENANT, applicationId, candidate, job, CREATOR, "Subject", "L1 Interview",
                InterviewMode.ONLINE, start, start.plusHours(1));
        fresh.addAttendee("panelist@example.com", PANELIST);
        Interview interview = interviewRepository.save(fresh);

        String panelist = TestJwtIssuer.accessToken(PANELIST, "panelist", "INTERVIEW_PANELIST", TENANT, Set.of("interview.feedback"));
        mockMvc.perform(post("/api/v1/interviews/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + panelist)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SubmitFeedbackRequest(
                                4, 4, 4, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE))))
                .andExpect(status().isCreated());
        return new Pair(interview, applicationId);
    }

    /** What the pre-Part-B image does: application-service's staff API, with the panelist's own token. */
    private int userMoves(Pair pair) throws Exception {
        String panelist = TestJwtIssuer.accessToken(PANELIST, "panelist", "INTERVIEW_PANELIST", TENANT,
                Set.of("interview.feedback", "candidate.view"));
        HttpRequest request = HttpRequest.newBuilder(URI.create(APPLICATION_SERVICE.baseUrl()
                        + "/api/v1/applications/" + pair.applicationId() + "/status"))
                .header("Authorization", "Bearer " + panelist)
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"action\":\"l1.feedback\"}"))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
