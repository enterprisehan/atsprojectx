package com.handigital.talenthiring.interviewservice.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Runs the real Flyway scripts up to V3 on a throwaway container, seeds rows the
 * way the old one-scorecard-per-interview schema allowed, then applies V4.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PanelistFeedbackMigrationTest {

    private static final String TENANT = "tenant-migration";
    private static final String OTHER_TENANT = "tenant-other";

    private final PostgreSQLContainer database = new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
            .withDatabaseName("interview_v4_migration_db");

    private JdbcTemplate jdbc;
    private UUID interviewA;
    private UUID interviewB;
    private UUID otherTenantInterview;
    private List<Map<String, Object>> rowsBeforeV4;

    @BeforeAll
    void migrateToV3ThenSeedThenApplyV4() {
        database.start();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                database.getJdbcUrl(), database.getUsername(), database.getPassword());
        jdbc = new JdbcTemplate(dataSource);

        flyway(dataSource, "3").migrate();

        interviewA = insertInterview(TENANT);
        interviewB = insertInterview(TENANT);
        otherTenantInterview = insertInterview(OTHER_TENANT);
        insertFeedback(TENANT, interviewA, 9, "SYNCHRONIZED");
        insertFeedback(TENANT, interviewB, 9, "FAILED");
        insertFeedback(OTHER_TENANT, otherTenantInterview, 9, null);
        jdbc.update("update interview_feedback set updated_by_user_id = 12 where interview_id = ?", interviewB);

        rowsBeforeV4 = allRows();
        assertEquals(3, rowsBeforeV4.size());

        // The old schema refused a second author on the same interview.
        assertThrows(DuplicateKeyException.class, () -> insertFeedback(TENANT, interviewA, 21, null));

        flyway(dataSource, "4").migrate();
    }

    @AfterAll
    void stopDatabase() {
        database.stop();
    }

    @Test
    void v4_preservesEveryExistingRowExactly_includingItsAuthor() {
        assertEquals(rowsBeforeV4, allRows());
    }

    @Test
    void v4_allowsDifferentAuthorsOnOneInterview_andRefusesASecondRowForTheSameAuthor() {
        UUID interview = insertInterview(TENANT);
        insertFeedback(TENANT, interview, 21, null);
        insertFeedback(TENANT, interview, 22, null);

        assertThrows(DuplicateKeyException.class, () -> insertFeedback(TENANT, interview, 21, null));

        assertEquals(2, jdbc.queryForObject(
                "select count(*) from interview_feedback where interview_id = ?", Integer.class, interview));
    }

    @Test
    void v4_constraintIsScopedToTenantInterviewAndAuthor() {
        assertEquals(List.of("uq_interview_feedback_tenant_interview_author"), jdbc.queryForList("""
                select conname from pg_constraint
                where conrelid = 'interview_feedback'::regclass and contype = 'u'
                """, String.class));
        assertEquals(List.of("tenant_id", "interview_id", "creator_user_id"), jdbc.queryForList("""
                select a.attname
                from pg_constraint c
                join unnest(c.conkey) with ordinality as k(attnum, position) on true
                join pg_attribute a on a.attrelid = c.conrelid and a.attnum = k.attnum
                where c.conname = 'uq_interview_feedback_tenant_interview_author'
                order by k.position
                """, String.class));
    }

    @Test
    void v4_recordsSuccessInFlywayHistory() {
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "select success from flyway_schema_history where version = '4'", Boolean.class));
    }

    private static Flyway flyway(DriverManagerDataSource dataSource, String target) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    private List<Map<String, Object>> allRows() {
        return jdbc.queryForList("""
                select id, tenant_id, interview_id, application_id, candidate_id, creator_user_id, updated_by_user_id,
                       technical_rating, domain_rating, communication_rating, strengths, weaknesses, comments,
                       recommendation, status_synchronized, sync_status, created_at, updated_at
                from interview_feedback
                where interview_id in (?, ?, ?)
                order by id
                """, interviewA, interviewB, otherTenantInterview);
    }

    private UUID insertInterview(String tenantId) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into interviews (id, tenant_id, application_id, candidate_id, job_id, creator_user_id, subject,
                                        round, mode, scheduled_at, end_at, status, created_at, updated_at)
                values (?, ?, ?, 501, ?, 9, 'Subject', 'L1 Interview', 'ONLINE',
                        now(), now() + interval '1 hour', 'SCHEDULED', now(), now())
                """, id, tenantId, UUID.randomUUID(), UUID.randomUUID());
        return id;
    }

    private void insertFeedback(String tenantId, UUID interview, int author, String syncStatus) {
        jdbc.update("""
                insert into interview_feedback (id, tenant_id, interview_id, application_id, candidate_id,
                                                creator_user_id, technical_rating, domain_rating, communication_rating,
                                                strengths, recommendation, sync_status)
                values (?, ?, ?, ?, 501, ?, 4, 4, 4, 'Seeded strengths', 'HIRE', ?)
                """, UUID.randomUUID(), tenantId, interview, UUID.randomUUID(), author, syncStatus);
    }
}
