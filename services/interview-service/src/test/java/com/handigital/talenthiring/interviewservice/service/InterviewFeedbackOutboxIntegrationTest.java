package com.handigital.talenthiring.interviewservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Saving the first feedback, closing the panel and writing the event happen in one
 * transaction with no remote call. Real PostgreSQL, real transactions. No signing
 * key is configured here, so this also shows events waiting safely without one.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewFeedbackOutboxIntegrationTest {

    private static final String TENANT = "tenant-outbox";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime START = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);
    private static final Set<String> PERMS = Set.of("interview.feedback", "candidate.view");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private InterviewFeedbackCoordinator coordinator;

    @Autowired
    private InterviewOutboxStore store;

    @Autowired
    private InterviewPanelOutcomeRelay relay;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void clean() {
        jdbc.execute("delete from interview_outbox");
        jdbc.execute("delete from interview_feedback");
        jdbc.execute("delete from interview_attendees");
        jdbc.execute("delete from interviews");
    }

    @Test
    void firstSubmission_closesThePanel_andEnqueuesOneEvent_inOneTransaction() throws Exception {
        Interview interview = interview("L1 Interview", 21);

        submit(interview, 21).andExpect(status().isCreated());

        assertNotNull(closedAt(interview));
        Map<String, Object> event = jdbc.queryForMap("""
                select tenant_id, application_id, event_type, event_version, status, attempts, claimed_at,
                       payload ->> 'eventId' as payload_event, id::text as id, payload ->> 'action' as action,
                       payload ->> 'interviewId' as payload_interview, payload ->> 'applicationId' as payload_application,
                       (payload ->> 'candidateId')::int as payload_candidate, payload ->> 'jobId' as payload_job
                from interview_outbox where interview_id = ?
                """, interview.getId());
        assertEquals(TENANT, event.get("tenant_id"));
        assertEquals(interview.getApplicationId(), event.get("application_id"));
        assertEquals("InterviewPanelCompleted", event.get("event_type"));
        assertEquals(1, event.get("event_version"));
        assertEquals("PENDING", event.get("status"));
        assertEquals(0, event.get("attempts"));
        assertNull(event.get("claimed_at"));
        assertEquals(event.get("id"), event.get("payload_event"));
        assertEquals("l1.feedback", event.get("action"));
        assertEquals(interview.getId().toString(), event.get("payload_interview"));
        assertEquals(interview.getApplicationId().toString(), event.get("payload_application"));
        assertEquals(501, event.get("payload_candidate"));
        assertEquals(interview.getJobId().toString(), event.get("payload_job"));
    }

    @Test
    void l2Round_queuesL2Feedback() throws Exception {
        Interview interview = interview("L2 Interview", 21);

        submit(interview, 21).andExpect(status().isCreated());

        assertEquals("l2.feedback", jdbc.queryForObject(
                "select payload ->> 'action' from interview_outbox where interview_id = ?", String.class, interview.getId()));
    }

    @Test
    void aRoundWithoutAPipelineAction_neitherClosesNorEnqueues() throws Exception {
        Interview interview = interview("Technical", 21);

        submit(interview, 21).andExpect(status().isCreated());

        assertNull(closedAt(interview));
        assertEquals(0, events(interview));
    }

    @Test
    void laterFeedback_addsNoEvent() throws Exception {
        Interview interview = interview("L1 Interview", 21, 22);

        submit(interview, 21).andExpect(status().isCreated());
        OffsetDateTime closed = closedAt(interview);
        submit(interview, 22).andExpect(status().isCreated());

        assertEquals(1, events(interview));
        assertTrue(closed.isEqual(closedAt(interview)));
    }

    @Test
    void saveFailure_rollsBackFeedbackClosureAndEvent() {
        Interview interview = interview("L1 Interview", 21);

        // Rating 9 breaks the database's check constraint, after the panel closed in this transaction.
        InterviewFeedback invalid = scorecard(interview, 21, 9);
        assertThrows(RuntimeException.class,
                () -> coordinator.persistFeedbackAndClosePanel(invalid, OffsetDateTime.now(IST)));

        assertNull(closedAt(interview));
        assertEquals(0, events(interview));
        assertEquals(0, jdbc.queryForObject("select count(*) from interview_feedback", Integer.class));
    }

    @Test
    void concurrentFirstSubmissions_createOneEvent() throws Exception {
        Integer[] panel = {21, 22, 23, 24, 25, 26};
        Interview interview = interview("L1 Interview", panel);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(panel.length);
        List<Future<?>> running = new ArrayList<>();
        for (Integer panelist : panel) {
            running.add(pool.submit(() -> {
                start.await();
                submit(interview, panelist).andExpect(status().isCreated());
                return null;
            }));
        }
        start.countDown();
        for (Future<?> submission : running) {
            submission.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(1, events(interview));
        assertEquals(panel.length, jdbc.queryForObject("select count(*) from interview_feedback", Integer.class));
        assertNotNull(closedAt(interview));
    }

    @Test
    void firstTransactionRollsBack_secondOneEnqueues() throws Exception {
        Interview interview = interview("L1 Interview", 21);
        CountDownLatch firstHoldsTheLock = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);

        Future<?> first = pool.submit(() -> transaction.executeWithoutResult(status -> {
            assertTrue(store.closePanelAndEnqueue(interview, "l1.feedback", OffsetDateTime.now(IST)));
            firstHoldsTheLock.countDown();
            try {
                secondStarted.await(30, TimeUnit.SECONDS);
                // Long enough for the second transaction to reach the row lock and wait on it.
                Thread.sleep(700);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            status.setRollbackOnly();
        }));
        assertTrue(firstHoldsTheLock.await(30, TimeUnit.SECONDS));

        Future<InterviewFeedback> second = pool.submit(() -> {
            secondStarted.countDown();
            return coordinator.persistFeedbackAndClosePanel(scorecard(interview, 21, 4), OffsetDateTime.now(IST));
        });
        first.get(30, TimeUnit.SECONDS);
        assertNotNull(second.get(30, TimeUnit.SECONDS));
        pool.shutdown();

        assertEquals(1, events(interview));
        assertNotNull(closedAt(interview));
    }

    @Test
    void closingThePanel_doesNotChangeInterviewUpdatedAt() throws Exception {
        Interview interview = interview("L1 Interview", 21);
        Object before = jdbc.queryForObject("select updated_at from interviews where id = ?", Object.class, interview.getId());

        submit(interview, 21).andExpect(status().isCreated());

        assertEquals(before, jdbc.queryForObject("select updated_at from interviews where id = ?", Object.class, interview.getId()));
    }

    @Test
    void savingAnInterviewLoadedBeforeThePanelClosed_cannotReopenIt() throws Exception {
        Interview interview = interview("L1 Interview", 21);
        Interview loadedEarlier = interviewRepository.findByIdAndTenantId(interview.getId(), TENANT).orElseThrow();

        submit(interview, 21).andExpect(status().isCreated());
        OffsetDateTime closed = closedAt(interview);
        loadedEarlier.setSubject("Renamed afterwards");
        interviewRepository.saveAndFlush(loadedEarlier);

        assertEquals("Renamed afterwards", jdbc.queryForObject(
                "select subject from interviews where id = ?", String.class, interview.getId()));
        assertTrue(closed.isEqual(closedAt(interview)));
    }

    @Test
    void noRemoteCall_duringSubmission() throws Exception {
        Interview interview = interview("L1 Interview", 21);

        submit(interview, 21).andExpect(status().isCreated());

        verifyNoInteractions(applicationServiceClient);
    }

    @Test
    void withoutASigningKey_theRelayClaimsNothing_andTheEventWaits() throws Exception {
        Interview interview = interview("L1 Interview", 21);
        submit(interview, 21).andExpect(status().isCreated());

        InterviewPanelOutcomeRelay.RunSummary run = relay.runOnce(OffsetDateTime.now(IST).plusDays(1));

        assertEquals(0, run.claimed());
        Map<String, Object> event = jdbc.queryForMap(
                "select status, attempts, claimed_at from interview_outbox where interview_id = ?", interview.getId());
        assertEquals("PENDING", event.get("status"));
        assertEquals(0, event.get("attempts"));
        assertNull(event.get("claimed_at"));
    }

    @Test
    void thePayloadHoldsNoScorecardOrPersonalData() throws Exception {
        Interview interview = interview("L1 Interview", 21);
        submit(interview, 21).andExpect(status().isCreated());

        String payload = jdbc.queryForObject(
                "select payload::text from interview_outbox where interview_id = ?", String.class, interview.getId());

        assertFalse(payload.contains("Strengths"));
        assertFalse(payload.contains("Comments"));
        assertFalse(payload.contains(TENANT));
        assertFalse(payload.contains("panelist.21"));
        assertThat(payload).doesNotContain("Recommend");
    }

    // ----------------------------------------------------------------- helpers

    private org.springframework.test.web.servlet.ResultActions submit(Interview interview, int panelist) throws Exception {
        String token = TestJwtIssuer.accessToken(panelist, "panelist." + panelist, "INTERVIEW_PANELIST", TENANT, PERMS);
        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 4, 4, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE);
        return mockMvc.perform(post("/api/v1/interviews/" + interview.getId() + "/feedback")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    private Interview interview(String round, Integer... panel) {
        Interview interview = new Interview(TENANT, UUID.randomUUID(), 501, UUID.randomUUID(), 9, "Subject", round,
                InterviewMode.ONLINE, START, START.plusHours(1));
        for (Integer panelist : panel) {
            interview.addAttendee("panelist" + panelist + "@example.com", panelist);
        }
        return interviewRepository.save(interview);
    }

    private static InterviewFeedback scorecard(Interview interview, int author, int rating) {
        return new InterviewFeedback(TENANT, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                author, rating, 4, 4, null, null, null, HiringRecommendation.HIRE, OffsetDateTime.now(IST));
    }

    private OffsetDateTime closedAt(Interview interview) {
        return jdbc.queryForObject("select panel_closed_at from interviews where id = ?", OffsetDateTime.class, interview.getId());
    }

    private int events(Interview interview) {
        return jdbc.queryForObject("select count(*) from interview_outbox where interview_id = ?", Integer.class, interview.getId());
    }
}
