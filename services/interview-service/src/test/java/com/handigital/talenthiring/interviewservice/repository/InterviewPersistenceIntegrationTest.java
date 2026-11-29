package com.handigital.talenthiring.interviewservice.repository;

import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewAttendee;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.entity.InterviewStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Persistence round-trips against the Testcontainers PostgreSQL database
 * (TestDatabaseIsolation), migrated by the real Flyway V1 and validated by
 * Hibernate ddl-auto=validate on context start. Each test rolls back.
 */
@SpringBootTest
@Transactional
class InterviewPersistenceIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime START = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);
    private static final OffsetDateTime END = START.plusHours(1);

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private InterviewAttendeeRepository attendeeRepository;

    @Autowired
    private InterviewFeedbackRepository feedbackRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Flyway flyway;

    @Autowired
    private Environment environment;

    @Test
    void runsAgainstIsolatedDatabaseWithExpectedMigrationsApplied() {
        assertTrue(environment.getProperty("spring.datasource.url").startsWith("jdbc:tc:"));

        MigrationInfo[] applied = flyway.info().applied();
        assertTrue(applied.length >= 6, "Expected at least V1 to V6 migrations to be applied");
        assertEquals("1", applied[0].getVersion().getVersion());
        assertEquals("create interviews", applied[0].getDescription());
        assertEquals("2", applied[1].getVersion().getVersion());
        assertEquals("prevent concurrent duplicate interviews", applied[1].getDescription());
        assertEquals("3", applied[2].getVersion().getVersion());
        assertEquals("create interview feedback", applied[2].getDescription());
        assertEquals("4", applied[3].getVersion().getVersion());
        assertEquals("panelist specific feedback", applied[3].getDescription());
        assertEquals("5", applied[4].getVersion().getVersion());
        assertEquals("interview outbox", applied[4].getDescription());
        assertEquals("6", applied[5].getVersion().getVersion());
        assertEquals("create audit outbox", applied[5].getDescription());

        Integer indexCount = jdbcTemplate.queryForObject(
                "select count(*) from pg_indexes where tablename = 'interviews' and indexname = 'uq_interviews_tenant_app_active_round'",
                Integer.class
        );
        assertEquals(1, indexCount, "Partial unique index uq_interviews_tenant_app_active_round must exist");

        Integer feedbackUniqueCount = jdbcTemplate.queryForObject(
                "select count(*) from pg_indexes where tablename = 'interview_feedback' and indexname = 'uq_interview_feedback_tenant_interview_author'",
                Integer.class
        );
        assertEquals(1, feedbackUniqueCount, "Unique constraint uq_interview_feedback_tenant_interview_author must exist");

        Integer oldFeedbackUniqueCount = jdbcTemplate.queryForObject(
                "select count(*) from pg_indexes where tablename = 'interview_feedback' and indexname = 'uq_interview_feedback_tenant_interview'",
                Integer.class
        );
        assertEquals(0, oldFeedbackUniqueCount, "V4 must drop the one-scorecard-per-interview constraint");
    }

    @Test
    void concurrentDuplicateActiveInterviewOnSameRound_isRejectedByUniqueIndex() {
        UUID appId = UUID.randomUUID();
        Interview first = persist(newInterview(TENANT_A, appId, 501, UUID.randomUUID(), 9));
        assertNotNull(first.getId());

        Interview duplicate = newInterview(TENANT_A, appId, 501, UUID.randomUUID(), 9);
        assertThrows(PersistenceException.class, () -> persist(duplicate));
    }

    @Test
    void cancelledInterviewAllowsNewScheduledInterviewOnSameRound() {
        UUID appId = UUID.randomUUID();
        Interview first = persist(newInterview(TENANT_A, appId, 501, UUID.randomUUID(), 9));
        first.cancel("Candidate rescheduled", START.minusDays(1));
        persist(first);

        Interview replacement = newInterview(TENANT_A, appId, 501, UUID.randomUUID(), 9);
        replacement.reschedule(START.plusDays(1), END.plusDays(1));
        Interview savedReplacement = persist(replacement);
        assertNotNull(savedReplacement.getId());
        assertEquals(InterviewStatus.SCHEDULED, savedReplacement.getStatus());
    }

    @Test
    void createAndReadByTenant() {
        Interview saved = persist(newInterview(TENANT_A));

        Interview found = interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_A).orElseThrow();

        assertNotNull(found.getId());
        assertEquals(TENANT_A, found.getTenantId());
        assertEquals(saved.getApplicationId(), found.getApplicationId());
        assertEquals(Integer.valueOf(501), found.getCandidateId());
        assertEquals(Integer.valueOf(9), found.getCreatorUserId());
        assertEquals("Backend engineer — L1", found.getSubject());
        assertTrue(START.isEqual(found.getScheduledAt()));
        assertTrue(END.isEqual(found.getEndAt()));
        assertEquals("Bring ID proof", found.getInstructions());
        assertEquals(InterviewStatus.SCHEDULED, found.getStatus());
        assertNull(found.getCancelledAt());
    }

    @Test
    void sameIdWithWrongTenant_returnsEmpty() {
        Interview saved = persist(newInterview(TENANT_A));

        assertTrue(interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_B).isEmpty());
    }

    @Test
    void findAllByTenant_onlyReturnsThatTenantOrderedBySchedule() {
        Interview later = newInterview(TENANT_A);
        later.reschedule(START.plusDays(1), END.plusDays(1));
        persist(later);
        Interview earlier = persist(newInterview(TENANT_A));
        persist(newInterview(TENANT_B));

        List<Interview> found = interviewRepository.findAllByTenantIdOrderByScheduledAtAsc(TENANT_A);

        assertEquals(List.of(earlier.getId(), later.getId()), found.stream().map(Interview::getId).toList());
    }

    @Test
    void findByApplicationId_isTenantScoped() {
        Interview a = persist(newInterview(TENANT_A));
        Interview b = newInterview(TENANT_B, a.getApplicationId(), a.getCandidateId(), a.getJobId(), 9);
        persist(b);

        List<Interview> found = interviewRepository
                .findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(TENANT_A, a.getApplicationId());

        assertEquals(List.of(a.getId()), ids(found));
    }

    @Test
    void findByCandidateId_isTenantScoped() {
        Interview a = persist(newInterview(TENANT_A));
        persist(newInterview(TENANT_B, UUID.randomUUID(), a.getCandidateId(), UUID.randomUUID(), 9));
        persist(newInterview(TENANT_A, UUID.randomUUID(), 777, UUID.randomUUID(), 9));

        List<Interview> found = interviewRepository
                .findAllByTenantIdAndCandidateIdOrderByScheduledAtAsc(TENANT_A, a.getCandidateId());

        assertEquals(List.of(a.getId()), ids(found));
    }

    @Test
    void findByJobId_isTenantScoped() {
        Interview a = persist(newInterview(TENANT_A));
        persist(newInterview(TENANT_B, UUID.randomUUID(), 501, a.getJobId(), 9));
        persist(newInterview(TENANT_A, UUID.randomUUID(), 501, UUID.randomUUID(), 9));

        List<Interview> found = interviewRepository
                .findAllByTenantIdAndJobIdOrderByScheduledAtAsc(TENANT_A, a.getJobId());

        assertEquals(List.of(a.getId()), ids(found));
    }

    @Test
    void findByCreator_isTenantScoped() {
        Interview a = persist(newInterview(TENANT_A, UUID.randomUUID(), 501, UUID.randomUUID(), 42));
        persist(newInterview(TENANT_B, UUID.randomUUID(), 501, UUID.randomUUID(), 42));
        persist(newInterview(TENANT_A, UUID.randomUUID(), 501, UUID.randomUUID(), 43));

        List<Interview> found = interviewRepository
                .findAllByTenantIdAndCreatorUserIdOrderByScheduledAtAsc(TENANT_A, 42);

        assertEquals(List.of(a.getId()), ids(found));
    }

    @Test
    void statusRoundAndMode_arePersistedAsStrings() {
        Interview interview = newInterview(TENANT_A);
        interview.setRound("Technical");
        interview.setMode(InterviewMode.OFFLINE);
        interview.setLocation("Conference Room A");
        Interview saved = persist(interview);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "select status, round, mode, location from interviews where id = ?", saved.getId());

        assertEquals("SCHEDULED", row.get("status"));
        assertEquals("Technical", row.get("round"));
        assertEquals("OFFLINE", row.get("mode"));
        assertEquals("Conference Room A", row.get("location"));

        Interview found = interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_A).orElseThrow();
        assertEquals("Technical", found.getRound());
        assertEquals(InterviewMode.OFFLINE, found.getMode());
    }

    @Test
    void cancel_persistsCancelledStatusWithTimestampAndReason() {
        Interview saved = persist(newInterview(TENANT_A));
        OffsetDateTime cancelledAt = OffsetDateTime.of(2026, 10, 11, 18, 30, 0, 0, IST);

        interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_A).orElseThrow()
                .cancel("Candidate requested a new slot", cancelledAt);
        flushAndClear();

        Interview found = interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_A).orElseThrow();
        assertEquals(InterviewStatus.CANCELLED, found.getStatus());
        assertTrue(cancelledAt.isEqual(found.getCancelledAt()));
        assertEquals("Candidate requested a new slot", found.getCancellationReason());
        assertEquals("CANCELLED",
                jdbcTemplate.queryForObject("select status from interviews where id = ?", String.class, saved.getId()));
    }

    @Test
    void attendees_persistWithTenantAndNormalizedEmail() {
        Interview interview = newInterview(TENANT_A);
        interview.addAttendee("  Panel.One@Example.com ", 31);
        interview.addAttendee("panel.two@example.com", null);
        Interview saved = persist(interview);

        Interview found = interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_A).orElseThrow();
        List<InterviewAttendee> attendees = found.getAttendees();

        assertEquals(List.of("panel.one@example.com", "panel.two@example.com"),
                attendees.stream().map(InterviewAttendee::getEmail).toList());
        assertEquals(Integer.valueOf(31), attendees.get(0).getUserId());
        assertNull(attendees.get(1).getUserId());
        attendees.forEach(a -> {
            assertEquals(TENANT_A, a.getTenantId());
            assertNotNull(a.getCreatedAt());
        });
    }

    @Test
    void attendeeLookups_areTenantScoped() {
        Interview a = newInterview(TENANT_A);
        a.addAttendee("panel@example.com", 31);
        persist(a);
        Interview b = newInterview(TENANT_B);
        b.addAttendee("panel@example.com", 31);
        persist(b);

        List<InterviewAttendee> byUser = attendeeRepository.findAllByTenantIdAndUserId(TENANT_A, 31);
        List<InterviewAttendee> byEmail = attendeeRepository.findAllByTenantIdAndEmail(
                TENANT_A, InterviewAttendee.normalizeEmail("Panel@Example.com"));

        assertEquals(1, byUser.size());
        assertEquals(a.getId(), byUser.get(0).getInterview().getId());
        assertEquals(1, byEmail.size());
        assertEquals(a.getId(), byEmail.get(0).getInterview().getId());
    }

    @Test
    void duplicateAttendeeEmailOnSameInterview_isRejected() {
        Interview interview = newInterview(TENANT_A);
        interview.addAttendee("panel@example.com", null);
        interview.addAttendee("PANEL@example.com", null);
        interviewRepository.save(interview);

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void timestamps_arePopulatedAndUpdatedAtMovesOnUpdate() {
        Interview saved = persist(newInterview(TENANT_A));

        // Read the stored values back: PostgreSQL keeps microseconds, the JVM clock may have more.
        Interview found = interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_A).orElseThrow();
        OffsetDateTime createdAt = found.getCreatedAt();
        OffsetDateTime firstUpdatedAt = found.getUpdatedAt();
        assertNotNull(createdAt);
        assertNotNull(firstUpdatedAt);
        assertTrue(createdAt.isEqual(firstUpdatedAt));

        found.setSubject("Renamed");
        flushAndClear();

        Interview reloaded = interviewRepository.findByIdAndTenantId(saved.getId(), TENANT_A).orElseThrow();
        assertTrue(createdAt.isEqual(reloaded.getCreatedAt()));
        assertTrue(reloaded.getUpdatedAt().isAfter(firstUpdatedAt));
        assertEquals("Renamed", reloaded.getSubject());
    }

    @Test
    void endBeforeStart_isRejectedByDatabase() {
        Interview interview = newInterview(TENANT_A);
        interview.reschedule(START, START.minusMinutes(30));
        interviewRepository.save(interview);

        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void cancelledStatusWithoutCancelledAt_isRejectedByDatabase() {
        Interview saved = persist(newInterview(TENANT_A));

        assertThrows(Exception.class, () -> jdbcTemplate.update(
                "update interviews set status = 'CANCELLED' where id = ?", saved.getId()));
    }

    @Test
    void unknownStatusOrMode_isRejectedByDatabase() {
        Interview saved = persist(newInterview(TENANT_A));

        assertThrows(Exception.class, () -> jdbcTemplate.update(
                "update interviews set mode = 'Online' where id = ?", saved.getId()));
    }

    @Test
    void feedback_persistedAndRetrievedByTenant() {
        Interview interview = persist(newInterview(TENANT_A));
        OffsetDateTime now = OffsetDateTime.now(IST);

        InterviewFeedback feedback = new InterviewFeedback(
                TENANT_A,
                interview.getId(),
                interview.getApplicationId(),
                interview.getCandidateId(),
                9,
                5,
                4,
                3,
                "Strong coding and algorithm knowledge",
                "Needs more practice with distributed tracing",
                "Strong candidate overall, passed L1",
                HiringRecommendation.STRONG_HIRE,
                now
        );
        InterviewFeedback saved = feedbackRepository.save(feedback);
        flushAndClear();

        InterviewFeedback found = feedbackRepository
                .findByTenantIdAndInterviewIdAndCreatorUserId(TENANT_A, interview.getId(), 9)
                .orElseThrow();

        assertEquals(saved.getId(), found.getId());
        assertEquals(TENANT_A, found.getTenantId());
        assertEquals(interview.getId(), found.getInterviewId());
        assertEquals(interview.getApplicationId(), found.getApplicationId());
        assertEquals(interview.getCandidateId(), found.getCandidateId());
        assertEquals(Integer.valueOf(9), found.getCreatorUserId());
        assertEquals(5, found.getTechnicalRating());
        assertEquals(4, found.getDomainRating());
        assertEquals(3, found.getCommunicationRating());
        assertEquals("Strong coding and algorithm knowledge", found.getStrengths());
        assertEquals("Needs more practice with distributed tracing", found.getWeaknesses());
        assertEquals("Strong candidate overall, passed L1", found.getComments());
        assertEquals(HiringRecommendation.STRONG_HIRE, found.getRecommendation());
        assertNotNull(found.getCreatedAt());
        assertNull(found.getUpdatedByUserId());
        assertNull(found.getStatusSynchronized());
        assertNull(found.getSyncStatus());

        // Update feedback to test auditing and sync status persistence
        found.update(5, 5, 4, "Even stronger", "None", "Exceptional", HiringRecommendation.STRONG_HIRE, 12, now.plusMinutes(10));
        found.markSyncStatus(Boolean.TRUE, "SYNCHRONIZED");
        feedbackRepository.save(found);
        flushAndClear();

        InterviewFeedback reloaded = feedbackRepository.findByTenantIdAndInterviewIdAndCreatorUserId(TENANT_A, interview.getId(), 9).orElseThrow();
        assertEquals(Integer.valueOf(9), reloaded.getCreatorUserId(), "Original creator must be preserved");
        assertEquals(Integer.valueOf(12), reloaded.getUpdatedByUserId(), "Updated by user must be recorded");
        assertEquals(Boolean.TRUE, reloaded.getStatusSynchronized());
        assertEquals("SYNCHRONIZED", reloaded.getSyncStatus());

        // Cross-tenant lookup returns empty
        assertTrue(feedbackRepository.findByTenantIdAndInterviewIdAndCreatorUserId(TENANT_B, interview.getId(), 9).isEmpty());
    }

    @Test
    void feedback_differentAuthorsOnSameInterview_areBothKept() {
        Interview interview = persist(newInterview(TENANT_A));
        OffsetDateTime now = OffsetDateTime.now(IST);

        feedbackRepository.save(new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 4, 4, 4, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE, now
        ));
        feedbackRepository.save(new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                12, 3, 3, 3, "Other strengths", "Other weaknesses", "Other comments", HiringRecommendation.NO_HIRE, now
        ));
        flushAndClear();

        assertEquals(2, feedbackRepository.findAllByTenantIdAndInterviewIdOrderByCreatedAtAsc(TENANT_A, interview.getId()).size());
        assertTrue(feedbackRepository.findAllByTenantIdAndInterviewIdOrderByCreatedAtAsc(TENANT_B, interview.getId()).isEmpty());
    }

    @Test
    void feedback_duplicateForSameAuthorOnSameInterview_isRejectedByUniqueConstraint() {
        Interview interview = persist(newInterview(TENANT_A));
        OffsetDateTime now = OffsetDateTime.now(IST);

        InterviewFeedback first = new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 4, 4, 4, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE, now
        );
        feedbackRepository.save(first);
        flushAndClear();

        InterviewFeedback duplicate = new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 3, 3, 3, "Other strengths", "Other weaknesses", "Other comments", HiringRecommendation.NO_HIRE, now
        );
        feedbackRepository.save(duplicate);
        assertThrows(PersistenceException.class, entityManager::flush);
    }

    @Test
    void feedback_ratingOutOfRange_rejectedByDatabaseConstraint() {
        Interview interview = persist(newInterview(TENANT_A));
        OffsetDateTime now = OffsetDateTime.now(IST);

        // Technical rating 6 > 5
        assertThrows(Exception.class, () -> jdbcTemplate.update(
                "insert into interview_feedback (id, tenant_id, interview_id, application_id, candidate_id, " +
                        "creator_user_id, technical_rating, domain_rating, communication_rating, recommendation, created_at, updated_at) " +
                        "values (?, ?, ?, ?, ?, ?, 6, 3, 3, 'HIRE', ?, ?)",
                UUID.randomUUID(), TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, now, now));

        // Communication rating 0 < 1
        assertThrows(Exception.class, () -> jdbcTemplate.update(
                "insert into interview_feedback (id, tenant_id, interview_id, application_id, candidate_id, " +
                        "creator_user_id, technical_rating, domain_rating, communication_rating, recommendation, created_at, updated_at) " +
                        "values (?, ?, ?, ?, ?, ?, 3, 3, 0, 'HIRE', ?, ?)",
                UUID.randomUUID(), TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, now, now));
    }

    @Test
    void feedback_invalidRecommendation_rejectedByDatabaseConstraint() {
        Interview interview = persist(newInterview(TENANT_A));
        OffsetDateTime now = OffsetDateTime.now(IST);

        assertThrows(Exception.class, () -> jdbcTemplate.update(
                "insert into interview_feedback (id, tenant_id, interview_id, application_id, candidate_id, " +
                        "creator_user_id, technical_rating, domain_rating, communication_rating, recommendation, created_at, updated_at) " +
                        "values (?, ?, ?, ?, ?, ?, 4, 4, 4, 'MAYBE', ?, ?)",
                UUID.randomUUID(), TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, now, now));
    }

    private Interview newInterview(String tenantId) {
        return newInterview(tenantId, UUID.randomUUID(), 501, UUID.randomUUID(), 9);
    }

    private Interview newInterview(String tenantId, UUID applicationId, Integer candidateId, UUID jobId,
                                   Integer creatorUserId) {
        Interview interview = new Interview(tenantId, applicationId, candidateId, jobId, creatorUserId,
                "Backend engineer — L1", "L1 Interview", InterviewMode.ONLINE, START, END);
        interview.setJoinUrl("https://meet.example.com/abc");
        interview.setInstructions("Bring ID proof");
        return interview;
    }

    private Interview persist(Interview interview) {
        Interview saved = interviewRepository.save(interview);
        flushAndClear();
        return saved;
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static List<UUID> ids(List<Interview> interviews) {
        return interviews.stream().map(Interview::getId).toList();
    }
}
