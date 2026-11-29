package com.handigital.talenthiring.jobservice.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Stage A1 (EUX-P0-01): the audit-outbox claim-token migration moved from a
 * duplicate {@code V19} to {@code V21} with byte-identical SQL, while the
 * freelancer {@code V19} and {@code V20} stay as they are.
 *
 * <p>Covers the clean path, the upgrade path of a database that already ran the
 * freelancer V19/V20 (the local Compose history), V21's idempotency, and the
 * documented recovery for a developer database that recorded the claim-token
 * script as version 19 — including why {@code flyway repair} is not that
 * recovery. Runs only on its own disposable PostgreSQL container.
 */
class AuditOutboxClaimTokenV21MigrationTest {

    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:17-alpine");
    private static final String DATABASE_NAME = "job_v21_migration_db";

    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName(DATABASE_NAME);

    private static final String V21_SCRIPT = "V21__add_audit_outbox_claim_token.sql";
    private static final String OLD_V19_SCRIPT = "V19__add_audit_outbox_claim_token.sql";

    @BeforeAll
    static void startDisposableDatabase() {
        DATABASE.start();
        requireDisposableTarget();
    }

    @AfterAll
    static void removeDisposableDatabase() {
        DATABASE.stop();
    }

    @BeforeEach
    void cleanDisposableDatabase() {
        flyway(null).clean();
    }

    // ------------------------------------------------------------------------------------------

    @Test
    void cleanDatabase_migratesThroughV21_withFreelancerV19V20AndClaimTokenV21() throws Exception {
        MigrateResult result = flyway(null).migrate();

        assertThat(result.success).isTrue();
        assertThat(result.targetSchemaVersion).isEqualTo("21");
        assertThat(historyRow("19")).isEqualTo("freelancer engagement and job options|V19__freelancer_engagement_and_job_options.sql|true");
        assertThat(historyRow("20")).isEqualTo("requirement reference options and milestone rules|V20__requirement_reference_options_and_milestone_rules.sql|true");
        assertThat(historyRow("21")).isEqualTo("add audit outbox claim token|" + V21_SCRIPT + "|true");

        assertClaimTokenSchemaPresent();
        assertThat(tableExists("job_option_categories")).isTrue();
        assertThat(tableExists("job_milestones")).isTrue();
    }

    @Test
    void databaseAtV20_withFreelancerHistory_upgradesByApplyingOnlyV21() throws Exception {
        flyway("20").migrate();
        assertThat(columnExists("audit_outbox", "claim_token")).isFalse();
        assertThatThrownBy(() -> insertOutboxRow("PROCESSING"))
                .as("V18's status check has no PROCESSING before V21")
                .isInstanceOf(SQLException.class);

        MigrateResult result = flyway(null).migrate();

        assertThat(result.migrationsExecuted).isEqualTo(1);
        assertThat(result.migrations).extracting(m -> m.version).containsExactly("21");
        assertThat(historyRow("19")).startsWith("freelancer engagement and job options|");
        assertClaimTokenSchemaPresent();
        insertOutboxRow("PROCESSING");
    }

    @Test
    void v21Sql_isIdempotent_whenExecutedAgain() throws Exception {
        flyway(null).migrate();
        insertOutboxRow("PENDING");

        exec(v21Sql());
        exec(v21Sql());

        assertClaimTokenSchemaPresent();
        assertThat(count("SELECT COUNT(*) FROM pg_indexes WHERE tablename = 'audit_outbox' "
                + "AND indexname IN ('idx_job_audit_outbox_claim', 'idx_job_audit_outbox_claim_expires')"))
                .isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM audit_outbox")).isEqualTo(1);
    }

    @Test
    void claimTokenRecordedAsV19_failsValidation_untilOnlyThatRowIsDeleted_thenMigratesCleanly() throws Exception {
        simulateDeveloperDatabaseThatRanClaimTokenAsV19();

        assertThatThrownBy(() -> flyway(null).validate())
                .as("Flyway must refuse a version-19 row that is not the freelancer migration")
                .isInstanceOf(FlywayException.class);
        assertThatThrownBy(() -> flyway(null).migrate()).isInstanceOf(FlywayException.class);
        assertThat(tableExists("job_option_categories")).isFalse();

        // Documented recovery (docs/deployment/JOB_SERVICE_FLYWAY_V19_CLAIM_TOKEN_RECOVERY.md):
        // remove only the claim-token's version-19 history row, then let Flyway migrate.
        int deleted = update("DELETE FROM flyway_schema_history WHERE version = '19' AND script = '" + OLD_V19_SCRIPT + "'");
        assertThat(deleted).isEqualTo(1);

        MigrateResult result = flyway(null).migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrations).extracting(m -> m.version).containsExactly("19", "20", "21");
        assertThat(historyRow("19")).startsWith("freelancer engagement and job options|");
        assertThat(tableExists("job_option_categories")).isTrue();
        assertClaimTokenSchemaPresent();
        flyway(null).validate();
    }

    @Test
    void flywayRepair_isNotARecovery_forClaimTokenRecordedAsV19() throws Exception {
        simulateDeveloperDatabaseThatRanClaimTokenAsV19();

        flyway(null).repair();

        // repair realigns the version-19 row to the freelancer script without running it …
        assertThat(historyRow("19")).startsWith("freelancer engagement and job options|");
        assertThat(tableExists("job_option_categories")).isFalse();
        // … so the next migrate runs V20 against tables that were never created.
        assertThatThrownBy(() -> flyway(null).migrate()).isInstanceOf(FlywayException.class);
    }

    // ------------------------------------------------------------------------------------------

    /** History V1–V18 plus the claim-token SQL recorded as version 19, as on fix/platform-hardening. */
    private void simulateDeveloperDatabaseThatRanClaimTokenAsV19() throws Exception {
        flyway("18").migrate();
        exec(v21Sql());
        Integer claimTokenChecksum = Arrays.stream(flyway(null).info().all())
                .filter(i -> i.getVersion() != null && "21".equals(i.getVersion().getVersion()))
                .map(MigrationInfo::getChecksum)
                .findFirst().orElseThrow();
        exec("INSERT INTO flyway_schema_history (installed_rank, version, description, type, script, checksum, "
                + "installed_by, installed_on, execution_time, success) VALUES ("
                + "(SELECT MAX(installed_rank) + 1 FROM flyway_schema_history), '19', 'add audit outbox claim token', "
                + "'SQL', '" + OLD_V19_SCRIPT + "', " + claimTokenChecksum + ", CURRENT_USER, NOW(), 5, TRUE)");
        assertClaimTokenSchemaPresent();
    }

    private void assertClaimTokenSchemaPresent() throws SQLException {
        assertThat(columnType("audit_outbox", "claim_token")).isEqualTo("uuid");
        assertThat(columnType("audit_outbox", "claim_expires_at")).isEqualTo("timestamp with time zone");
        assertThat(strings("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                + "WHERE conname = 'ck_job_audit_outbox_status'"))
                .singleElement().asString().contains("PROCESSING", "PENDING", "DELIVERED", "FAILED");
        assertThat(strings("SELECT indexname FROM pg_indexes WHERE tablename = 'audit_outbox' ORDER BY indexname"))
                .contains("idx_job_audit_outbox_claim", "idx_job_audit_outbox_claim_expires");
    }

    private void insertOutboxRow(String status) throws SQLException {
        OffsetDateTime now = OffsetDateTime.now();
        exec("INSERT INTO audit_outbox (id, event_id, tenant_id, action, module, entity_type, status, "
                + "next_attempt_at, occurred_at) VALUES ('" + UUID.randomUUID() + "', '" + UUID.randomUUID()
                + "', 'tenant-v21', 'TEST', 'JOB', 'JOB', '" + status + "', '" + now + "', '" + now + "')");
    }

    private static String v21Sql() throws IOException {
        try (InputStream in = AuditOutboxClaimTokenV21MigrationTest.class.getClassLoader()
                .getResourceAsStream("db/migration/" + V21_SCRIPT)) {
            assertThat(in).as("classpath:db/migration/%s", V21_SCRIPT).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private String historyRow(String version) throws SQLException {
        List<String> rows = strings("SELECT description || '|' || script || '|' || success FROM flyway_schema_history "
                + "WHERE version = '" + version + "'");
        assertThat(rows).as("history rows for version %s", version).hasSize(1);
        return rows.get(0);
    }

    private boolean tableExists(String table) throws SQLException {
        return count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' "
                + "AND table_name = '" + table + "'") == 1;
    }

    private boolean columnExists(String table, String column) throws SQLException {
        return count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND table_name = '" + table + "' AND column_name = '" + column + "'") == 1;
    }

    private String columnType(String table, String column) throws SQLException {
        List<String> types = strings("SELECT data_type FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND table_name = '" + table + "' AND column_name = '" + column + "'");
        assertThat(types).as("%s.%s", table, column).hasSize(1);
        return types.get(0);
    }

    // ------------------------------------------------------------------------------------------ JDBC / Flyway

    private static void requireDisposableTarget() {
        if (!DATABASE.isRunning()) {
            throw new IllegalStateException("The disposable migration database is not running; refusing to connect.");
        }
        String expectedPrefix = "jdbc:postgresql://" + DATABASE.getHost() + ":"
                + DATABASE.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/" + DATABASE_NAME;
        if (!DATABASE.getJdbcUrl().startsWith(expectedPrefix)) {
            throw new IllegalStateException("The migration database URL is not this class's disposable container; "
                    + "refusing to connect.");
        }
    }

    private static Connection connect() throws SQLException {
        requireDisposableTarget();
        return DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    }

    private static Flyway flyway(String target) {
        requireDisposableTarget();
        var config = Flyway.configure()
                .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(false);
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static void exec(String sql) throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static int update(String sql) throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            return s.executeUpdate(sql);
        }
    }

    private static long count(String sql) throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static List<String> strings(String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }
}
