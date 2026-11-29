package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What the receiver does with an event: applied, replayed, satisfied otherwise, or refused. Real DB and locks. */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewPanelOutcomeServiceTest extends InterviewPanelOutcomeTestSupport {

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.public-key", () -> pem(INTERVIEW_SERVICE_KEYS));
    }

    @BeforeEach
    void clean() {
        cleanDatabase();
    }

    private ResultActions deliver(UUID applicationId, UUID eventId, String action) throws Exception {
        return postOutcome(applicationId, token(applicationId, eventId), body(eventId, applicationId, action));
    }

    // ------------------------------------------------------------------- applied

    @ParameterizedTest
    @CsvSource({
            "L1_SCHEDULE, l1.feedback, L1_FEEDBACK",
            "CANDIDATE_RESCHEDULE, l1.feedback, L1_FEEDBACK",
            "PANEL_RESCHEDULE, l1.feedback, L1_FEEDBACK",
            "L2_SCHEDULE, l2.feedback, L2_FEEDBACK",
    })
    void anEventFromAValidStatus_isApplied_andConfirmsThisEvent(String from, String action, String to) throws Exception {
        UUID applicationId = save(TENANT_A, from).getId();
        UUID eventId = UUID.randomUUID();

        deliver(applicationId, eventId, action)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.alreadyApplied").value(false))
                .andExpect(jsonPath("$.appliedByThisEvent").value(true))
                .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                .andExpect(jsonPath("$.applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.applicationStatus").value(to));

        assertEquals(to, statusOf(applicationId));
        Map<String, Object> history = jdbcTemplate.queryForMap("""
                select from_status, to_status, action, reason, actor_user_id, actor_role, correlation_id
                from application_status_history where application_id = ?
                """, applicationId);
        assertEquals(from, history.get("from_status"));
        assertEquals(to, history.get("to_status"));
        assertEquals(action, history.get("action"));
        assertEquals(null, history.get("reason"));
        assertEquals(null, history.get("actor_user_id"));
        assertEquals("system", history.get("actor_role"));
        assertEquals(eventId.toString(), history.get("correlation_id"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"})
    void l2Feedback_fromARescheduleStatus_isRefused_mirroringTheStaffRule(String from) throws Exception {
        UUID applicationId = save(TENANT_A, from).getId();

        deliver(applicationId, UUID.randomUUID(), "l2.feedback")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_IN_INTERVIEW_STAGE"));

        assertEquals(from, statusOf(applicationId));
    }

    // -------------------------------------------------------------------- replay

    @Test
    void theSameEventAgain_isAReplay_thatConfirmsThisEvent_withNoNewHistoryRow() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();
        deliver(applicationId, eventId, "l1.feedback").andExpect(status().isOk());

        deliver(applicationId, eventId, "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false))
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.appliedByThisEvent").value(true))
                .andExpect(jsonPath("$.eventId").value(eventId.toString()));

        assertEquals(1, historyRows(applicationId));
    }

    @Test
    void aReplay_afterTheApplicationMovedOn_stillConfirmsThisEvent_andMovesNothing() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();
        deliver(applicationId, eventId, "l1.feedback").andExpect(status().isOk());
        jdbcTemplate.update("update applications set status = 'L1_SELECTED' where id = ?", applicationId);

        deliver(applicationId, eventId, "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appliedByThisEvent").value(true));

        assertEquals("L1_SELECTED", statusOf(applicationId));
    }

    // --------------------------------------------- event identity: not this event

    @Test
    void anotherEvent_atTheTarget_isSatisfiedOtherwise_andDoesNotClaimToBeApplied() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID firstEvent = UUID.randomUUID();
        deliver(applicationId, firstEvent, "l1.feedback").andExpect(status().isOk());
        UUID secondEvent = UUID.randomUUID();

        deliver(applicationId, secondEvent, "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false))
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.appliedByThisEvent").value(false))
                .andExpect(jsonPath("$.eventId").value(secondEvent.toString()));

        assertEquals(1, historyRows(applicationId));
    }

    @Test
    void aLateEvent_afterTheActionAndAMoveOn_neverMovesTheApplicationBackwards() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        deliver(applicationId, UUID.randomUUID(), "l1.feedback").andExpect(status().isOk());
        jdbcTemplate.update("update applications set status = 'L1_SELECTED' where id = ?", applicationId);

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appliedByThisEvent").value(false));

        assertEquals("L1_SELECTED", statusOf(applicationId));
        assertEquals(1, historyRows(applicationId));
    }

    @Test
    void aSecondInterviewOnTheSameRound_stillAdvances_fromASourceStatus() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        deliver(applicationId, UUID.randomUUID(), "l1.feedback").andExpect(status().isOk());
        jdbcTemplate.update("update applications set status = 'PANEL_RESCHEDULE' where id = ?", applicationId);

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true));

        assertEquals("L1_FEEDBACK", statusOf(applicationId));
        assertEquals(2, historyRows(applicationId));
    }

    // ------------------------------------------------------------------ conflicts

    @Test
    void anEventIdRecordedOnAnotherApplication_is409() throws Exception {
        UUID first = save(TENANT_A, "L1_SCHEDULE").getId();
        var secondApplication = saveAnother(TENANT_A, "L1_SCHEDULE");
        UUID second = secondApplication.getId();
        UUID eventId = UUID.randomUUID();
        deliver(first, eventId, "l1.feedback").andExpect(status().isOk());

        postOutcome(second, token(second, eventId),
                body(eventId, second, secondApplication.getCandidateId(), JOB_ID, "l1.feedback"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("EVENT_ID_CONFLICT"));

        assertEquals("L1_SCHEDULE", statusOf(second));
    }

    @Test
    void anEventIdRecordedForAnotherAction_is409() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();
        deliver(applicationId, eventId, "l1.feedback").andExpect(status().isOk());

        deliver(applicationId, eventId, "l2.feedback")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("EVENT_ID_CONFLICT"));
    }

    @Test
    void anotherCandidateOrJob_is409_andNothingMoves() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();

        postOutcome(applicationId, token(applicationId, eventId),
                body(eventId, applicationId, 999, JOB_ID, "l1.feedback"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("PANEL_OUTCOME_CONFLICT"));
        postOutcome(applicationId, token(applicationId, eventId),
                body(eventId, applicationId, CANDIDATE_ID, UUID.randomUUID(), "l1.feedback"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("PANEL_OUTCOME_CONFLICT"));

        assertEquals("L1_SCHEDULE", statusOf(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SCREENING", "HOLD", "L1_SELECTED", "DROP", "UNKNOWN_LEGACY_VALUE"})
    void anApplicationNotWhereTheActionStarts_withNoSuchHistory_is409(String status) throws Exception {
        UUID applicationId = save(TENANT_A, status).getId();

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_IN_INTERVIEW_STAGE"));

        assertEquals(status, statusOf(applicationId));
    }

    // ------------------------------------- the stage a reschedule was entered from

    /** Each row is "FROM>TO", one second after the last; "null" is a null from_status. */
    private void moves(UUID applicationId, String... rows) {
        for (String row : rows) {
            String[] move = row.split(">");
            jdbcTemplate.update("""
                    insert into application_status_history
                        (id, application_id, tenant_id, from_status, to_status, action, created_at)
                    values (?, ?, ?, ?, ?, ?, (
                        select coalesce(max(created_at), now() - interval '1 hour') + interval '1 second'
                        from application_status_history where application_id = ?))
                    """, UUID.randomUUID(), applicationId, TENANT_A, fromStatus(move), move[1], actionOf(move),
                    applicationId);
        }
    }

    /** The same rows as moves, all with one created_at, after everything already recorded. */
    private void movesAtTheSameInstant(UUID applicationId, String... rows) {
        OffsetDateTime instant = OffsetDateTime.now().plusHours(1);
        for (String row : rows) {
            String[] move = row.split(">");
            jdbcTemplate.update("""
                    insert into application_status_history
                        (id, application_id, tenant_id, from_status, to_status, action, created_at)
                    values (?, ?, ?, ?, ?, ?, ?)
                    """, UUID.randomUUID(), applicationId, TENANT_A, fromStatus(move), move[1], actionOf(move), instant);
        }
    }

    private static String fromStatus(String[] move) {
        return "null".equals(move[0]) ? null : move[0];
    }

    private static String actionOf(String[] move) {
        return "L1_FEEDBACK".equals(move[1]) ? "l1.feedback" : null;
    }

    private void assertAppliedByThisEvent(UUID applicationId) throws Exception {
        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(true))
                .andExpect(jsonPath("$.appliedByThisEvent").value(true));

        assertEquals("L1_FEEDBACK", statusOf(applicationId));
    }

    @ParameterizedTest
    @CsvSource({
            "CANDIDATE_RESCHEDULE, L2_SCHEDULE",
            "CANDIDATE_RESCHEDULE, L2_FEEDBACK",
            "CANDIDATE_RESCHEDULE, HR_ROUND",
            "CANDIDATE_RESCHEDULE, MANAGERIAL_ROUND",
            "PANEL_RESCHEDULE, L2_SCHEDULE",
            "PANEL_RESCHEDULE, L2_FEEDBACK",
            "PANEL_RESCHEDULE, HR_ROUND",
            "PANEL_RESCHEDULE, MANAGERIAL_ROUND",
    })
    void aLateL1Event_onARescheduleOfALaterStage_isSatisfied_andMovesNothing(String reschedule, String source)
            throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L1_SCHEDULE>L1_FEEDBACK", "L1_FEEDBACK>L1_SELECTED", source + ">" + reschedule);

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.applied").value(false))
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.appliedByThisEvent").value(false))
                .andExpect(jsonPath("$.applicationStatus").value(reschedule));

        assertEquals(reschedule, statusOf(applicationId));
        assertEquals(3, historyRows(applicationId));
    }

    @ParameterizedTest
    @CsvSource({
            "CANDIDATE_RESCHEDULE, L2_SCHEDULE",
            "CANDIDATE_RESCHEDULE, MANAGERIAL_ROUND",
            "PANEL_RESCHEDULE, L2_FEEDBACK",
            "PANEL_RESCHEDULE, HR_ROUND",
    })
    void aLateL1Event_onALaterStage_withNoL1FeedbackInHistory_is409_andMovesNothing(String reschedule, String source)
            throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, source + ">" + reschedule);

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_IN_INTERVIEW_STAGE"));

        assertEquals(reschedule, statusOf(applicationId));
        assertEquals(1, historyRows(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"})
    void anL1Event_onARescheduleOfL1Schedule_isApplied(String reschedule) throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L1_SCHEDULE>" + reschedule);

        assertAppliedByThisEvent(applicationId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"})
    void aSecondL1Panel_onARescheduleOfL1Feedback_isApplied(String reschedule) throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L1_SCHEDULE>L1_FEEDBACK", "L1_FEEDBACK>" + reschedule);

        assertAppliedByThisEvent(applicationId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"})
    void anApplicationBackAtL1_afterHoldAndResume_stillAdvances_thoughItOncePassedL1(String reschedule)
            throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId,
                "L1_SCHEDULE>L1_FEEDBACK", "L1_FEEDBACK>L1_SELECTED", "L1_SELECTED>L2_SCHEDULE",
                "L2_SCHEDULE>" + reschedule, reschedule + ">L2_SCHEDULE",
                "L2_SCHEDULE>HOLD", "HOLD>SCREENING", "SCREENING>INTERVIEW_READY", "INTERVIEW_READY>L1_SCHEDULE",
                "L1_SCHEDULE>" + reschedule);

        assertAppliedByThisEvent(applicationId);
    }

    @ParameterizedTest
    @CsvSource({
            "CANDIDATE_RESCHEDULE, PANEL_RESCHEDULE",
            "PANEL_RESCHEDULE, CANDIDATE_RESCHEDULE",
    })
    void aChainOfReschedules_ofALaterStage_isFollowedToItsSource(String first, String last) throws Exception {
        UUID applicationId = save(TENANT_A, last).getId();
        moves(applicationId, "L1_SCHEDULE>L1_FEEDBACK", "L2_SCHEDULE>" + first, first + ">" + last, last + ">" + last);

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appliedByThisEvent").value(false));

        assertEquals(last, statusOf(applicationId));
    }

    @ParameterizedTest
    @CsvSource({
            "CANDIDATE_RESCHEDULE, PANEL_RESCHEDULE",
            "PANEL_RESCHEDULE, CANDIDATE_RESCHEDULE",
    })
    void aChainOfReschedules_ofL1_isFollowedToItsSource(String first, String last) throws Exception {
        UUID applicationId = save(TENANT_A, last).getId();
        moves(applicationId, "L1_SCHEDULE>" + first, first + ">" + last);

        assertAppliedByThisEvent(applicationId);
    }

    /** Documented fallback: with no source on record nothing is inferred, and the rule applies as it always has. */
    @ParameterizedTest
    @CsvSource({
            "CANDIDATE_RESCHEDULE, null>CANDIDATE_RESCHEDULE",
            "PANEL_RESCHEDULE, null>PANEL_RESCHEDULE",
            "CANDIDATE_RESCHEDULE, null>SCREENING",
            "PANEL_RESCHEDULE, null>SCREENING",
    })
    void aRescheduleWithNoSourceOnRecord_keepsTheExistingBehaviour(String reschedule, String row) throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, row);

        assertAppliedByThisEvent(applicationId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"})
    void aNullSource_onTheNewestReschedule_isNotReplacedByAnOlderSource(String reschedule) throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L2_SCHEDULE>" + reschedule, reschedule + ">L1_SCHEDULE", "null>" + reschedule);

        assertAppliedByThisEvent(applicationId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"})
    void theSameRefusedEventAgain_getsTheSameAnswer_andRecordsNothing(String reschedule) throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L1_SCHEDULE>L1_FEEDBACK", "L2_SCHEDULE>" + reschedule);
        UUID eventId = UUID.randomUUID();

        for (int delivery = 0; delivery < 2; delivery++) {
            deliver(applicationId, eventId, "l1.feedback")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.appliedByThisEvent").value(false));
        }

        assertEquals(reschedule, statusOf(applicationId));
        assertEquals(2, historyRows(applicationId));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"})
    void aReplayOfAnAppliedEvent_afterARescheduleOfALaterStage_stillConfirmsIt(String reschedule) throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L1_SCHEDULE>" + reschedule);
        UUID eventId = UUID.randomUUID();
        deliver(applicationId, eventId, "l1.feedback").andExpect(status().isOk());
        moves(applicationId, "L1_FEEDBACK>L1_SELECTED", "L1_SELECTED>L2_SCHEDULE", "L2_SCHEDULE>" + reschedule);
        jdbcTemplate.update("update applications set status = ? where id = ?", reschedule, applicationId);

        deliver(applicationId, eventId, "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyApplied").value(true))
                .andExpect(jsonPath("$.appliedByThisEvent").value(true));

        assertEquals(reschedule, statusOf(applicationId));
        assertEquals(5, historyRows(applicationId));
    }

    @ParameterizedTest
    @CsvSource({
            "CANDIDATE_RESCHEDULE, L1_FEEDBACK>CANDIDATE_RESCHEDULE, L2_SCHEDULE>CANDIDATE_RESCHEDULE",
            "CANDIDATE_RESCHEDULE, L2_SCHEDULE>CANDIDATE_RESCHEDULE, L1_FEEDBACK>CANDIDATE_RESCHEDULE",
            "PANEL_RESCHEDULE, null>PANEL_RESCHEDULE, HR_ROUND>PANEL_RESCHEDULE",
    })
    void tiedTimestamps_thatDisagreeOnTheSource_are409_notAGuess(String reschedule, String first, String second)
            throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L1_SCHEDULE>L1_FEEDBACK");
        movesAtTheSameInstant(applicationId, first, second);

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_IN_INTERVIEW_STAGE"));

        assertEquals(reschedule, statusOf(applicationId));
        assertEquals(3, historyRows(applicationId));
    }

    @ParameterizedTest
    @CsvSource({
            "L1_SELECTED>L2_SCHEDULE, L2_SCHEDULE>CANDIDATE_RESCHEDULE, CANDIDATE_RESCHEDULE",
            "L2_SCHEDULE>PANEL_RESCHEDULE, L1_SELECTED>L2_SCHEDULE, PANEL_RESCHEDULE",
            "L2_SCHEDULE>CANDIDATE_RESCHEDULE, CANDIDATE_RESCHEDULE>PANEL_RESCHEDULE, PANEL_RESCHEDULE",
            "CANDIDATE_RESCHEDULE>PANEL_RESCHEDULE, L2_SCHEDULE>CANDIDATE_RESCHEDULE, PANEL_RESCHEDULE",
            "L2_SCHEDULE>PANEL_RESCHEDULE, HR_ROUND>PANEL_RESCHEDULE, PANEL_RESCHEDULE",
    })
    void tiedTimestamps_thatDoNotChangeTheAnswer_stillFindALaterStage(String first, String second, String reschedule)
            throws Exception {
        UUID applicationId = save(TENANT_A, reschedule).getId();
        moves(applicationId, "L1_SCHEDULE>L1_FEEDBACK");
        movesAtTheSameInstant(applicationId, first, second);

        deliver(applicationId, UUID.randomUUID(), "l1.feedback")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appliedByThisEvent").value(false));

        assertEquals(reschedule, statusOf(applicationId));
    }

    // ---------------------------------------------------------------- concurrency

    @Test
    void concurrentDeliveriesOfOneEvent_moveTheApplicationOnce() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        UUID eventId = UUID.randomUUID();
        int workers = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        java.util.List<Future<Boolean>> running = new java.util.ArrayList<>();
        Callable<Boolean> delivery = () -> {
            start.await();
            return deliver(applicationId, eventId, "l1.feedback")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.appliedByThisEvent").value(true))
                    .andReturn().getResponse().getContentAsString().contains("\"applied\":true");
        };
        for (int i = 0; i < workers; i++) {
            running.add(pool.submit(delivery));
        }
        start.countDown();
        int applied = 0;
        for (Future<Boolean> result : running) {
            applied += result.get(60, TimeUnit.SECONDS) ? 1 : 0;
        }
        pool.shutdown();

        assertEquals(1, applied);
        assertEquals(1, historyRows(applicationId));
    }

    @Test
    void twoEventsConcurrently_oneAppliedOneSatisfied_oneHistoryRow() throws Exception {
        UUID applicationId = save(TENANT_A, "L1_SCHEDULE").getId();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        java.util.List<Future<String>> running = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            UUID eventId = UUID.randomUUID();
            running.add(pool.submit(() -> {
                start.await();
                return deliver(applicationId, eventId, "l1.feedback")
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.eventId").value(eventId.toString()))
                        .andReturn().getResponse().getContentAsString();
            }));
        }
        start.countDown();
        String first = running.get(0).get(60, TimeUnit.SECONDS);
        String second = running.get(1).get(60, TimeUnit.SECONDS);
        pool.shutdown();

        String both = first + second;
        assertEquals(1, both.split("\"appliedByThisEvent\":true", -1).length - 1, "exactly one event applied");
        assertEquals(1, both.split("\"appliedByThisEvent\":false", -1).length - 1, "the other is satisfied otherwise");
        assertEquals(1, historyRows(applicationId));
        assertEquals("L1_FEEDBACK", statusOf(applicationId));
    }

    // ------------------------------------------------- shared contract (the F1 lesson)

    @Test
    void theSharedContractEvent_isAccepted_andTheResponseMatchesTheSharedContract() throws Exception {
        // Interview Service's module owns the contract files, so both sides read one copy.
        java.nio.file.Path contracts = java.nio.file.Path.of("..", "interview-service", "src", "test", "resources", "contracts");
        String event = java.nio.file.Files.readString(contracts.resolve("interview-panel-outcome-event.json"));
        String expected = java.nio.file.Files.readString(contracts.resolve("interview-panel-outcome-response.json"));
        UUID eventId = UUID.fromString("6c4f1c2e-8f0b-4a53-9d11-0f6a1b7d2e01");
        UUID applicationInContract = UUID.fromString("9b2d4c66-3e1a-4f8b-a7c5-7d3e0f1a2b03");

        // Insert with the contract's own ID, which the repository's generator would not use.
        jdbcTemplate.update("""
                insert into applications (id, tenant_id, candidate_id, job_id, source, status)
                values (?, ?, ?, ?, 'portal', 'L1_SCHEDULE')
                """, applicationInContract, TENANT_A, CANDIDATE_ID, JOB_ID);

        String actual = postOutcome(applicationInContract, token(applicationInContract, eventId), event)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();
        assertEquals(json.readTree(expected), json.readTree(actual));
        assertEquals(ApplicationStatus.L1_FEEDBACK.name(), statusOf(applicationInContract));
    }
}
