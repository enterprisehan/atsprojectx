package com.handigital.talenthiring.interviewservice.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Runs the real Flyway scripts up to V4 on a throwaway container, seeds every shape
 * of existing feedback, then applies V5. Only interviews whose application has
 * already moved may close; every other one must still be able to produce its event.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InterviewOutboxMigrationTest {

    private static final String TENANT = "tenant-migration";
    private static final String OTHER_TENANT = "tenant-other";
    private static final String EARLIER = "2026-01-01 10:00:00+05:30";
    private static final String LATER = "2026-03-01 10:00:00+05:30";
    /** The statement InterviewRepository.closePanelIfOpen runs. */
    private static final String CLOSE =
            "update interviews set panel_closed_at = now() where id = ? and tenant_id = ? and panel_closed_at is null";

    private final PostgreSQLContainer database = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
            .withDatabaseName("interview_v5_migration_db");

    private JdbcTemplate jdbc;

    private UUID l1Synchronized;
    private UUID l2Synchronized;
    private UUID synchronizedPlusNotApplicable;
    private UUID twoSynchronized;
    private UUID failedOnly;
    private UUID failedPlusNotApplicable;
    private UUID nonPipelineRound;
    private UUID nullSyncStatus;
    private UUID noFeedback;
    private UUID sameApplicationL1;
    private UUID sameApplicationL2;
    private UUID tenantMismatched;
    private UUID synchronizedFlagWithoutStatus;
    private UUID cancelledSynchronized;
    private UUID secondL1Interview;

    private List<Map<String, Object>> feedbackBefore;
    private List<Map<String, Object>> interviewTimesBefore;
    private final Map<UUID, Object> closedBeforeAnyTest = new java.util.HashMap<>();

    @BeforeAll
    void migrateToV4ThenSeedThenApplyV5() {
        database.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                database.getJdbcUrl(), database.getUsername(), database.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        flyway(dataSource, "4").migrate();

        l1Synchronized = interview(TENANT, "L1 Interview");
        feedback(TENANT, l1Synchronized, 21, true, "SYNCHRONIZED", EARLIER);

        l2Synchronized = interview(TENANT, "L2 Interview");
        feedback(TENANT, l2Synchronized, 21, true, "SYNCHRONIZED", EARLIER);

        synchronizedPlusNotApplicable = interview(TENANT, "L1 Interview");
        feedback(TENANT, synchronizedPlusNotApplicable, 21, true, "SYNCHRONIZED", EARLIER);
        feedback(TENANT, synchronizedPlusNotApplicable, 22, null, "NOT_APPLICABLE", LATER);

        twoSynchronized = interview(TENANT, "L1 Interview");
        feedback(TENANT, twoSynchronized, 21, true, "SYNCHRONIZED", LATER);
        feedback(TENANT, twoSynchronized, 22, true, "SYNCHRONIZED", EARLIER);

        failedOnly = interview(TENANT, "L1 Interview");
        feedback(TENANT, failedOnly, 21, false, "FAILED", EARLIER);

        failedPlusNotApplicable = interview(TENANT, "L2 Interview");
        feedback(TENANT, failedPlusNotApplicable, 21, false, "FAILED", EARLIER);
        feedback(TENANT, failedPlusNotApplicable, 22, null, "NOT_APPLICABLE", EARLIER);

        nonPipelineRound = interview(TENANT, "Technical");
        feedback(TENANT, nonPipelineRound, 21, null, "NOT_APPLICABLE", EARLIER);

        nullSyncStatus = interview(TENANT, "L1 Interview");
        feedback(TENANT, nullSyncStatus, 21, null, null, EARLIER);

        noFeedback = interview(TENANT, "L1 Interview");

        UUID sharedApplication = UUID.randomUUID();
        sameApplicationL1 = interview(TENANT, "L1 Interview", sharedApplication);
        feedback(TENANT, sameApplicationL1, 21, true, "SYNCHRONIZED", EARLIER);
        sameApplicationL2 = interview(TENANT, "L2 Interview", sharedApplication);
        feedback(TENANT, sameApplicationL2, 21, false, "FAILED", EARLIER);

        tenantMismatched = interview(TENANT, "L1 Interview");
        feedback(OTHER_TENANT, tenantMismatched, 21, true, "SYNCHRONIZED", EARLIER);

        synchronizedFlagWithoutStatus = interview(TENANT, "L1 Interview");
        feedback(TENANT, synchronizedFlagWithoutStatus, 21, true, null, EARLIER);

        UUID rescheduledApplication = UUID.randomUUID();
        cancelledSynchronized = interview(TENANT, "L1 Interview", rescheduledApplication);
        feedback(TENANT, cancelledSynchronized, 21, true, "SYNCHRONIZED", EARLIER);
        jdbc.update("update interviews set status = 'CANCELLED', cancelled_at = now() where id = ?", cancelledSynchronized);

        // A second L1 interview on that application: its own panel is still open.
        secondL1Interview = interview(TENANT, "L1 Interview", rescheduledApplication);

        feedbackBefore = feedbackRows();
        interviewTimesBefore = interviewTimes();

        flyway(dataSource, "5").migrate();

        jdbc.queryForList("select id, panel_closed_at from interviews")
                .forEach(row -> closedBeforeAnyTest.put((UUID) row.get("id"), row.get("panel_closed_at")));
    }

    @AfterAll
    void stopDatabase() {
        database.stop();
    }

    @Test
    void l1Synchronized_isClosed() {
        assertNotNull(closedAt(l1Synchronized));
    }

    @Test
    void l2Synchronized_isClosed() {
        assertNotNull(closedAt(l2Synchronized));
    }

    @Test
    void synchronizedPlusNotApplicable_isClosedOnce() {
        assertEquals(timestamp(EARLIER), closedAt(synchronizedPlusNotApplicable));
    }

    @Test
    void twoSynchronizedRows_closedAtTheEarliest() {
        assertEquals(timestamp(EARLIER), closedAt(twoSynchronized));
    }

    @Test
    void failedOnly_staysOpen() {
        assertNull(closedBeforeAnyTest.get(failedOnly));
    }

    @Test
    void failedPlusNotApplicable_staysOpen() {
        assertNull(closedAt(failedPlusNotApplicable));
    }

    @Test
    void nonPipelineRound_staysOpen() {
        assertNull(closedAt(nonPipelineRound));
    }

    @Test
    void nullSyncStatus_staysOpen() {
        assertNull(closedAt(nullSyncStatus));
    }

    @Test
    void noFeedback_staysOpen() {
        assertNull(closedAt(noFeedback));
    }

    @Test
    void sameApplication_l1Closed_l2FailedStaysOpen() {
        assertNotNull(closedAt(sameApplicationL1));
        assertNull(closedAt(sameApplicationL2));
    }

    @Test
    void tenantMismatchedFeedback_doesNotClose() {
        assertNull(closedAt(tenantMismatched));
    }

    @Test
    void statusSynchronizedWithoutSyncStatus_staysOpen() {
        assertNull(closedAt(synchronizedFlagWithoutStatus));
    }

    @Test
    void cancelledButSynchronized_isClosed_soItCanNeverProduceAnEvent() {
        assertNotNull(closedAt(cancelledSynchronized));
    }

    @Test
    void secondInterviewOnTheSameRound_stillAdvances() {
        assertNull(closedBeforeAnyTest.get(secondL1Interview));
        assertEquals(1, jdbc.update(CLOSE, secondL1Interview, TENANT));
    }

    @Test
    void feedbackRowsUnchanged() {
        assertEquals(feedbackBefore, feedbackRows());
    }

    @Test
    void interviewsUpdatedAtUnchanged() {
        assertEquals(interviewTimesBefore, interviewTimes());
    }

    @Test
    void noOutboxRowsCreated() {
        assertEquals(0, jdbc.queryForObject("select count(*) from interview_outbox", Integer.class));
    }

    @Test
    void afterV5_openInterview_stillEnqueuesItsEvent() {
        assertEquals(1, jdbc.update(CLOSE, failedOnly, TENANT), "a panel left open by the backfill can still close");
        assertEquals(0, jdbc.update(CLOSE, failedOnly, TENANT), "and only once");
    }

    @Test
    void afterV5_closedInterview_enqueuesNothing() {
        assertEquals(0, jdbc.update(CLOSE, l1Synchronized, TENANT));
        assertEquals(0, jdbc.update(CLOSE, cancelledSynchronized, TENANT));
    }

    @Test
    void v5_acceptsEveryStatus_andRefusesAnUnknownOne() {
        UUID event = outboxRow("PENDING");
        for (String status : List.of("FAILED", "PENDING", "ALREADY_SATISFIED")) {
            assertEquals(1, jdbc.update("update interview_outbox set status = ? where id = ?", status, event));
        }
        assertEquals(1, jdbc.update("update interview_outbox set status = 'DELIVERED' where id = ?", event));
        removeOutboxRow(event);

        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> outboxRow("SOMETHING_ELSE"));
    }

    @Test
    void v5_satisfiedAtIsEmptyAfterBackfill_andCrashCountStartsAtZero() {
        UUID event = outboxRow("PENDING");
        Map<String, Object> row = jdbc.queryForMap(
                "select satisfied_at, delivered_at, abandoned_claims from interview_outbox where id = ?", event);
        removeOutboxRow(event);

        assertNull(row.get("satisfied_at"));
        assertNull(row.get("delivered_at"));
        assertEquals(0, row.get("abandoned_claims"));
    }

    @Test
    void trigger_refusesLeavingDelivered() {
        UUID event = outboxRow("DELIVERED");
        for (String status : List.of("PENDING", "FAILED", "ALREADY_SATISFIED")) {
            assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> jdbc.update("update interview_outbox set status = ? where id = ?", status, event));
        }
        removeOutboxRow(event);
    }

    @Test
    void trigger_refusesAlreadySatisfiedToPendingOrFailed() {
        UUID event = outboxRow("ALREADY_SATISFIED");
        for (String status : List.of("PENDING", "FAILED")) {
            assertThrows(org.springframework.dao.DataAccessException.class,
                    () -> jdbc.update("update interview_outbox set status = ? where id = ?", status, event));
        }
        removeOutboxRow(event);
    }

    @Test
    void trigger_allowsAlreadySatisfiedToDelivered() {
        UUID event = outboxRow("ALREADY_SATISFIED");

        assertEquals(1, jdbc.update("update interview_outbox set status = 'DELIVERED' where id = ?", event));

        removeOutboxRow(event);
    }

    private UUID outboxRow(String status) {
        UUID event = UUID.randomUUID();
        jdbc.update("""
                insert into interview_outbox (id, tenant_id, interview_id, application_id, event_type, event_version,
                                              payload, status, next_attempt_at)
                values (?, ?, ?, ?, 'InterviewPanelCompleted', 1, '{}'::jsonb, ?, now())
                """, event, TENANT, noFeedback, UUID.randomUUID(), status);
        return event;
    }

    private void removeOutboxRow(UUID event) {
        jdbc.update("delete from interview_outbox where id = ?", event);
    }

    @Test
    void v5_recordsSuccessInFlywayHistory() {
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select success from flyway_schema_history where version = '5'", Boolean.class));
    }

    private static Flyway flyway(DriverManagerDataSource dataSource, String target) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    private Timestamp closedAt(UUID interview) {
        return jdbc.queryForObject("select panel_closed_at from interviews where id = ?", Timestamp.class, interview);
    }

    private Timestamp timestamp(String value) {
        return jdbc.queryForObject("select ?::timestamptz", Timestamp.class, value);
    }

    private List<Map<String, Object>> feedbackRows() {
        return jdbc.queryForList("""
                select id, tenant_id, interview_id, application_id, candidate_id, creator_user_id, updated_by_user_id,
                       technical_rating, domain_rating, communication_rating, strengths, weaknesses, comments,
                       recommendation, status_synchronized, sync_status, created_at, updated_at
                from interview_feedback order by id
                """);
    }

    private List<Map<String, Object>> interviewTimes() {
        return jdbc.queryForList("select id, status, updated_at from interviews order by id");
    }

    private UUID interview(String tenantId, String round) {
        return interview(tenantId, round, UUID.randomUUID());
    }

    private UUID interview(String tenantId, String round, UUID applicationId) {
        UUID id = UUID.randomUUID();
        String start = seedTime();
        jdbc.update("""
                insert into interviews (id, tenant_id, application_id, candidate_id, job_id, creator_user_id, subject,
                                        round, mode, scheduled_at, end_at, status, created_at, updated_at)
                values (?, ?, ?, 501, ?, 9, 'Subject', ?, 'ONLINE',
                        ?::timestamptz, ?::timestamptz + interval '1 hour', 'SCHEDULED', ?::timestamptz, ?::timestamptz)
                """, id, tenantId, applicationId, UUID.randomUUID(), round,
                start, start, EARLIER, EARLIER);
        return id;
    }

    private int seedCounter;

    /** A different start per row, so the duplicate-interview index never refuses the seed. */
    private String seedTime() {
        seedCounter++;
        return "2026-0" + (1 + seedCounter % 9) + "-" + String.format("%02d", 1 + seedCounter % 28) + " 09:00:00+05:30";
    }

    private void feedback(String tenantId, UUID interview, int author, Boolean synced, String syncStatus, String updatedAt) {
        jdbc.update("""
                insert into interview_feedback (id, tenant_id, interview_id, application_id, candidate_id,
                                                creator_user_id, technical_rating, domain_rating, communication_rating,
                                                strengths, recommendation, status_synchronized, sync_status,
                                                created_at, updated_at)
                values (?, ?, ?, ?, 501, ?, 4, 4, 4, 'Seeded strengths', 'HIRE', ?, ?, ?::timestamptz, ?::timestamptz)
                """, UUID.randomUUID(), tenantId, interview, UUID.randomUUID(), author, synced, syncStatus, updatedAt, updatedAt);
    }
}
