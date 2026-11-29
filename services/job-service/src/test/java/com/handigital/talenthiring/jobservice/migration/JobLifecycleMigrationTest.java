package com.handigital.talenthiring.jobservice.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V15 against a database already at V14 that holds every legacy status,
 * including DRAFT / PENDING_APPROVAL / APPROVED rows written after V14 ran
 * (its CHECK constraint still allowed them). Runs on its own disposable
 * PostgreSQL container, never on a configured database.
 */
class JobLifecycleMigrationTest {

    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:17-alpine");

    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName("job_lifecycle_migration_db");

    private static final String TENANT = "tenant-migration";

    private static final OffsetDateTime PUBLISHED_AT = OffsetDateTime.of(2026, 9, 1, 10, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime CLOSED_AT = OffsetDateTime.of(2026, 9, 20, 12, 0, 0, 0, ZoneOffset.UTC);

    /** Legacy status -> expected status after V15, in insertion order. */
    private static final Map<String, String> MAPPING = new LinkedHashMap<>();

    static {
        MAPPING.put("DRAFT", "ACTIVE");
        MAPPING.put("PENDING_APPROVAL", "ACTIVE");
        MAPPING.put("APPROVED", "ACTIVE");
        MAPPING.put("PUBLISHED", "ACTIVE");
        MAPPING.put("ON_HOLD", "HOLD");
        MAPPING.put("CLOSED", "CLOSED");
        MAPPING.put("ARCHIVED", "ARCHIVED");
    }

    private final Map<String, UUID> jobIdByLegacyStatus = new LinkedHashMap<>();

    @BeforeAll
    static void startDisposableDatabase() {
        DATABASE.start();
        requireDisposableTarget();
    }

    @AfterAll
    static void removeDisposableDatabase() {
        DATABASE.stop();
    }

    private static void requireDisposableTarget() {
        if (!DATABASE.isRunning()) {
            throw new IllegalStateException("The disposable migration database is not running; refusing to connect.");
        }
        String expectedPrefix = "jdbc:postgresql://" + DATABASE.getHost() + ":"
                + DATABASE.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/job_lifecycle_migration_db";
        if (!DATABASE.getJdbcUrl().startsWith(expectedPrefix)) {
            throw new IllegalStateException("The migration database URL is not this class's disposable container; "
                    + "refusing to connect.");
        }
    }

    private static Connection connect() throws SQLException {
        requireDisposableTarget();
        return DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    }

    private static Flyway flywayTo(String target) {
        requireDisposableTarget();
        return Flyway.configure()
                .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false)
                .target(target)
                .load();
    }

    @BeforeEach
    void migrateToV14AndSeedEveryLegacyStatus() throws Exception {
        flywayTo("14").clean();
        flywayTo("14").migrate();

        try (Connection connection = connect()) {
            int n = 0;
            for (String legacy : MAPPING.keySet()) {
                UUID id = UUID.randomUUID();
                jobIdByLegacyStatus.put(legacy, id);
                n++;
                try (PreparedStatement insert = connection.prepareStatement(
                        "INSERT INTO jobs (id, tenant_id, title, description, status, employment_type, work_mode, "
                                + "created_by_user_id, number_of_positions, client, published_at, closed_at) "
                                + "VALUES (?, ?, ?, ?, ?, 'FULL_TIME', 'REMOTE', 7, ?, ?, ?, ?)")) {
                    insert.setObject(1, id);
                    insert.setString(2, TENANT);
                    insert.setString(3, "Job " + legacy);
                    insert.setString(4, "Description " + legacy);
                    insert.setString(5, legacy);
                    insert.setInt(6, n);
                    insert.setString(7, "Client " + legacy);
                    // DRAFT never went live: no timestamp. Everything else has one.
                    insert.setObject(8, "DRAFT".equals(legacy) ? null : PUBLISHED_AT);
                    insert.setObject(9, "CLOSED".equals(legacy) ? CLOSED_AT : null);
                    insert.executeUpdate();
                }
            }

            UUID approved = jobIdByLegacyStatus.get("APPROVED");
            insertApprovalHistory(connection, approved, "SUBMITTED", "DRAFT", "PENDING_APPROVAL", null);
            insertApprovalHistory(connection, approved, "APPROVED", "PENDING_APPROVAL", "APPROVED", "Looks good");

            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO job_distributions (tenant_id, job_id, channel, status) VALUES (?, ?, 'HAN_CAREERS', 'PUBLISHED')")) {
                insert.setString(1, TENANT);
                insert.setObject(2, jobIdByLegacyStatus.get("PUBLISHED"));
                insert.executeUpdate();
            }
        }
    }

    private static void insertApprovalHistory(Connection connection, UUID jobId, String action, String previous,
                                              String next, String notes) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO job_approval_history (tenant_id, job_id, action, previous_status, new_status, notes, "
                        + "acted_by_user_id) VALUES (?, ?, ?, ?, ?, ?, 9)")) {
            insert.setString(1, TENANT);
            insert.setObject(2, jobId);
            insert.setString(3, action);
            insert.setString(4, previous);
            insert.setString(5, next);
            insert.setString(6, notes);
            insert.executeUpdate();
        }
    }

    @Test
    void everyLegacyStatusIsMappedToTheNewLifecycle() throws Exception {
        flywayTo("15").migrate();

        try (Connection connection = connect()) {
            for (Map.Entry<String, String> entry : MAPPING.entrySet()) {
                assertThat(statusOf(connection, jobIdByLegacyStatus.get(entry.getKey())))
                        .as("legacy %s", entry.getKey())
                        .isEqualTo(entry.getValue());
            }
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT DISTINCT status FROM jobs")) {
                List<String> statuses = new ArrayList<>();
                while (rs.next()) {
                    statuses.add(rs.getString(1));
                }
                assertThat(statuses).containsExactlyInAnyOrder("ACTIVE", "HOLD", "CLOSED", "ARCHIVED");
            }
        }
    }

    @Test
    void jobDataIsPreserved_activatedAtComesFromCreatedAt_andPublishedAtIsKeptAsLegacy() throws Exception {
        List<List<Object>> before = jobSnapshot("published_at");

        flywayTo("15").migrate();

        // Every column, published_at included (now legacy_published_at), is unchanged.
        assertThat(jobSnapshot("legacy_published_at")).isEqualTo(before);
        try (Connection connection = connect()) {
            assertThat(columnExists(connection, "jobs", "published_at")).isFalse();
            assertThat(columnExists(connection, "jobs", "legacy_published_at")).isTrue();
            assertThat(columnExists(connection, "jobs", "activated_at")).isTrue();
            assertThat(countActivatedAtNotCreatedAt(connection)).isZero();
            assertThat(timestampOf(connection, "legacy_published_at", jobIdByLegacyStatus.get("DRAFT"))).isNull();
            assertThat(timestampOf(connection, "legacy_published_at", jobIdByLegacyStatus.get("PUBLISHED")))
                    .isEqualTo(PUBLISHED_AT);
            // A job that was never published still has an activation time.
            assertThat(timestampOf(connection, "activated_at", jobIdByLegacyStatus.get("DRAFT"))).isNotNull();
        }
    }

    /**
     * The real upgrade path: jobs written before V14, then V14 (which sets
     * published_at = NOW() for drafts without one and publishes them), then
     * V15. activated_at must be each job's created_at, never V14's run time,
     * and legacy_published_at must hold exactly what V14 left behind.
     */
    @Test
    void jobsWrittenBeforeV14_getActivatedAtFromCreatedAt_andKeepTheirPostV14PublishedAtAsLegacy() throws Exception {
        flywayTo("15").clean();
        flywayTo("13").migrate();

        OffsetDateTime draftCreated = OffsetDateTime.of(2026, 8, 1, 9, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime publishedDraftCreated = OffsetDateTime.of(2026, 8, 2, 9, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime publishedDraftPublished = OffsetDateTime.of(2026, 8, 5, 14, 30, 0, 0, ZoneOffset.UTC);
        OffsetDateTime holdCreated = OffsetDateTime.of(2026, 8, 3, 9, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime holdPublished = OffsetDateTime.of(2026, 8, 10, 11, 15, 0, 0, ZoneOffset.UTC);
        OffsetDateTime unpublishedHoldCreated = OffsetDateTime.of(2026, 8, 4, 9, 0, 0, 0, ZoneOffset.UTC);

        UUID draft = UUID.randomUUID();
        UUID publishedDraft = UUID.randomUUID();
        UUID hold = UUID.randomUUID();
        UUID unpublishedHold = UUID.randomUUID();
        Map<UUID, OffsetDateTime> createdAt = new LinkedHashMap<>();
        createdAt.put(draft, draftCreated);
        createdAt.put(publishedDraft, publishedDraftCreated);
        createdAt.put(hold, holdCreated);
        createdAt.put(unpublishedHold, unpublishedHoldCreated);

        try (Connection connection = connect()) {
            insertJobAtV13(connection, draft, "DRAFT", draftCreated, null);
            insertJobAtV13(connection, publishedDraft, "DRAFT", publishedDraftCreated, publishedDraftPublished);
            insertJobAtV13(connection, hold, "ON_HOLD", holdCreated, holdPublished);
            insertJobAtV13(connection, unpublishedHold, "ON_HOLD", unpublishedHoldCreated, null);
            insertApprovalHistory(connection, draft, "SUBMITTED", "DRAFT", "PENDING_APPROVAL", "pre-V14 record");
        }
        List<List<Object>> approvalBefore = rows(
                "SELECT job_id, action, previous_status, new_status, notes, acted_by_user_id, acted_at "
                        + "FROM job_approval_history ORDER BY id");

        flywayTo("14").migrate();

        Map<UUID, OffsetDateTime> publishedAfterV14 = new LinkedHashMap<>();
        try (Connection connection = connect()) {
            for (UUID id : createdAt.keySet()) {
                publishedAfterV14.put(id, timestampOf(connection, "published_at", id));
            }
            // What V14 did: published every draft and stamped the one without a
            // published_at with its own run time, not the job's creation time.
            assertThat(statusOf(connection, draft)).isEqualTo("PUBLISHED");
            assertThat(statusOf(connection, publishedDraft)).isEqualTo("PUBLISHED");
            assertThat(publishedAfterV14.get(draft)).isNotNull().isAfter(draftCreated);
            assertThat(publishedAfterV14.get(publishedDraft)).isEqualTo(publishedDraftPublished);
            assertThat(publishedAfterV14.get(hold)).isEqualTo(holdPublished);
            assertThat(publishedAfterV14.get(unpublishedHold)).isNull();
        }

        flywayTo("15").migrate();

        try (Connection connection = connect()) {
            assertThat(countActivatedAtNotCreatedAt(connection)).isZero();
            for (Map.Entry<UUID, OffsetDateTime> entry : createdAt.entrySet()) {
                UUID id = entry.getKey();
                assertThat(timestampOf(connection, "activated_at", id)).as("activated_at of %s", id)
                        .isEqualTo(entry.getValue());
                assertThat(timestampOf(connection, "legacy_published_at", id)).as("legacy_published_at of %s", id)
                        .isEqualTo(publishedAfterV14.get(id));
            }

            assertThat(statusOf(connection, draft)).isEqualTo("ACTIVE");
            assertThat(statusOf(connection, publishedDraft)).isEqualTo("ACTIVE");
            assertThat(statusOf(connection, hold)).isEqualTo("HOLD");
            assertThat(statusOf(connection, unpublishedHold)).isEqualTo("HOLD");

            // The MIGRATED rows record the status V15 actually found: PUBLISHED
            // for the drafts V14 had already published.
            assertThat(migratedFrom(connection, draft)).isEqualTo("PUBLISHED");
            assertThat(migratedFrom(connection, publishedDraft)).isEqualTo("PUBLISHED");
            assertThat(migratedFrom(connection, hold)).isEqualTo("ON_HOLD");
            assertThat(migratedFrom(connection, unpublishedHold)).isEqualTo("ON_HOLD");

            assertThatThrownBy(() -> setStatus(connection, draft, "PUBLISHED"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_jobs_status");
        }
        assertThat(rows("SELECT job_id, action, previous_status, new_status, notes, acted_by_user_id, acted_at "
                + "FROM job_approval_history ORDER BY id")).isEqualTo(approvalBefore).hasSize(1);
    }

    @Test
    void everyChangedRowGetsAMigratedHistoryRowKeepingItsLegacyStatus() throws Exception {
        flywayTo("15").migrate();

        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT job_id, tenant_id, action, previous_status, new_status, reason, changed_by_user_id, "
                             + "changed_at FROM job_status_history ORDER BY id")) {
            Map<UUID, String[]> rows = new LinkedHashMap<>();
            while (rs.next()) {
                assertThat(rs.getString("tenant_id")).isEqualTo(TENANT);
                assertThat(rs.getString("action")).isEqualTo("MIGRATED");
                assertThat(rs.getObject("changed_by_user_id")).isNull();
                assertThat(rs.getObject("changed_at")).isNotNull();
                assertThat(rs.getString("reason")).startsWith("V15: legacy status " + rs.getString("previous_status"));
                rows.put(rs.getObject("job_id", UUID.class),
                        new String[]{rs.getString("previous_status"), rs.getString("new_status")});
            }

            assertThat(rows).hasSize(5);
            for (String legacy : List.of("DRAFT", "PENDING_APPROVAL", "APPROVED", "PUBLISHED", "ON_HOLD")) {
                assertThat(rows.get(jobIdByLegacyStatus.get(legacy)))
                        .as("history for legacy %s", legacy)
                        .containsExactly(legacy, MAPPING.get(legacy));
            }
            // Unchanged rows need no migration record.
            assertThat(rows).doesNotContainKeys(jobIdByLegacyStatus.get("CLOSED"), jobIdByLegacyStatus.get("ARCHIVED"));
        }
    }

    @Test
    void statusConstraintAndDefaultEnforceTheNewVocabulary() throws Exception {
        flywayTo("15").migrate();

        try (Connection connection = connect()) {
            UUID defaulted = UUID.randomUUID();
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO jobs (id, tenant_id, title, description, employment_type, work_mode, "
                            + "created_by_user_id) VALUES (?, ?, 'New', 'New job', 'FULL_TIME', 'REMOTE', 1)")) {
                insert.setObject(1, defaulted);
                insert.setString(2, TENANT);
                insert.executeUpdate();
            }
            assertThat(statusOf(connection, defaulted)).isEqualTo("ACTIVE");

            UUID target = jobIdByLegacyStatus.get("PUBLISHED");
            for (String allowed : List.of("HOLD", "CLOSED", "ARCHIVED", "ACTIVE")) {
                setStatus(connection, target, allowed);
                assertThat(statusOf(connection, target)).isEqualTo(allowed);
            }
            for (String legacy : List.of("DRAFT", "PENDING_APPROVAL", "APPROVED", "PUBLISHED", "ON_HOLD")) {
                assertThatThrownBy(() -> setStatus(connection, target, legacy))
                        .as("legacy %s must be rejected", legacy)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("ck_jobs_status");
            }
        }
    }

    @Test
    void approvalHistoryAndDistributionsAreLeftUntouched() throws Exception {
        List<List<Object>> approvalBefore = rows(
                "SELECT job_id, action, previous_status, new_status, notes, acted_by_user_id, acted_at "
                        + "FROM job_approval_history ORDER BY id");
        List<List<Object>> distributionsBefore = rows(
                "SELECT job_id, channel, status, published_at FROM job_distributions ORDER BY id");

        flywayTo("15").migrate();

        assertThat(rows("SELECT job_id, action, previous_status, new_status, notes, acted_by_user_id, acted_at "
                + "FROM job_approval_history ORDER BY id")).isEqualTo(approvalBefore).hasSize(2);
        assertThat(rows("SELECT job_id, channel, status, published_at FROM job_distributions ORDER BY id"))
                .isEqualTo(distributionsBefore).hasSize(1);
    }

    @Test
    void historyRowsGoWhenTheirJobIsDeleted() throws Exception {
        flywayTo("15").migrate();

        try (Connection connection = connect();
             PreparedStatement delete = connection.prepareStatement("DELETE FROM jobs WHERE id = ?")) {
            delete.setObject(1, jobIdByLegacyStatus.get("DRAFT"));
            delete.executeUpdate();

            try (PreparedStatement count = connection.prepareStatement(
                    "SELECT count(*) FROM job_status_history WHERE job_id = ?")) {
                count.setObject(1, jobIdByLegacyStatus.get("DRAFT"));
                try (ResultSet rs = count.executeQuery()) {
                    rs.next();
                    assertThat(rs.getInt(1)).isZero();
                }
            }
        }
    }

    // ---------- helpers ----------

    private List<List<Object>> jobSnapshot(String timestampColumn) throws SQLException {
        return rows("SELECT id, tenant_id, title, description, employment_type, work_mode, created_by_user_id, "
                + "number_of_positions, client, " + timestampColumn + ", closed_at, created_at, updated_at "
                + "FROM jobs ORDER BY title");
    }

    private static List<List<Object>> rows(String sql) throws SQLException {
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            List<List<Object>> result = new ArrayList<>();
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    row.add(rs.getObject(i));
                }
                result.add(row);
            }
            return result;
        }
    }

    private static String statusOf(Connection connection, UUID jobId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT status FROM jobs WHERE id = ?")) {
            select.setObject(1, jobId);
            try (ResultSet rs = select.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static void insertJobAtV13(Connection connection, UUID id, String status, OffsetDateTime createdAt,
                                       OffsetDateTime publishedAt) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO jobs (id, tenant_id, title, description, status, employment_type, work_mode, "
                        + "created_by_user_id, client, published_at, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'FULL_TIME', 'REMOTE', 7, 'Client', ?, ?, ?)")) {
            insert.setObject(1, id);
            insert.setString(2, TENANT);
            insert.setString(3, "Pre-V14 " + status + " " + id);
            insert.setString(4, "Written before V14");
            insert.setString(5, status);
            insert.setObject(6, publishedAt);
            insert.setObject(7, createdAt);
            insert.setObject(8, createdAt);
            insert.executeUpdate();
        }
    }

    private static int countActivatedAtNotCreatedAt(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT count(*) FROM jobs WHERE activated_at IS DISTINCT FROM created_at")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static String migratedFrom(Connection connection, UUID jobId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT previous_status FROM job_status_history WHERE job_id = ? AND action = 'MIGRATED'")) {
            select.setObject(1, jobId);
            try (ResultSet rs = select.executeQuery()) {
                assertThat(rs.next()).as("MIGRATED row for %s", jobId).isTrue();
                String previous = rs.getString(1);
                assertThat(rs.next()).as("exactly one MIGRATED row for %s", jobId).isFalse();
                return previous;
            }
        }
    }

    /** {@code column} is always one of this class's literal column names. */
    private static OffsetDateTime timestampOf(Connection connection, String column, UUID jobId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT " + column + " FROM jobs WHERE id = ?")) {
            select.setObject(1, jobId);
            try (ResultSet rs = select.executeQuery()) {
                rs.next();
                OffsetDateTime value = rs.getObject(1, OffsetDateTime.class);
                return value == null ? null : value.withOffsetSameInstant(ZoneOffset.UTC);
            }
        }
    }

    private static void setStatus(Connection connection, UUID jobId, String status) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement("UPDATE jobs SET status = ? WHERE id = ?")) {
            update.setString(1, status);
            update.setObject(2, jobId);
            update.executeUpdate();
        }
    }

    private static boolean columnExists(Connection connection, String table, String column) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT 1 FROM information_schema.columns WHERE table_name = ? AND column_name = ?")) {
            select.setString(1, table);
            select.setString(2, column);
            try (ResultSet rs = select.executeQuery()) {
                return rs.next();
            }
        }
    }
}
