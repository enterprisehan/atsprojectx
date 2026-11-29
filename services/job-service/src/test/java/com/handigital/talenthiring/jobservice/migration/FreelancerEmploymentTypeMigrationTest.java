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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V17 against a database already at V16 holding one job of every pre-V17
 * employment type. FREELANCER becomes storable, TEMPORARY stays, and no
 * existing row is converted (decisions D1/D2). Runs on its own disposable
 * PostgreSQL container, never on a configured database.
 */
class FreelancerEmploymentTypeMigrationTest {

    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:17-alpine");

    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName("job_freelancer_migration_db");

    private static final String TENANT = "tenant-migration";

    private static final List<String> PRE_V17_TYPES =
            List.of("FULL_TIME", "PART_TIME", "CONTRACT", "CONSULTANT", "INTERNSHIP", "TEMPORARY");

    private final Map<String, UUID> jobIdByType = new LinkedHashMap<>();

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
                + DATABASE.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/job_freelancer_migration_db";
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
    void migrateToV16AndSeedEveryEmploymentType() throws Exception {
        flywayTo("16").clean();
        flywayTo("16").migrate();

        jobIdByType.clear();
        try (Connection connection = connect()) {
            for (String type : PRE_V17_TYPES) {
                UUID id = UUID.randomUUID();
                insertJob(connection, id, type);
                jobIdByType.put(type, id);
            }
        }
    }

    @Test
    void beforeV17_freelancerIsRejected() throws Exception {
        try (Connection connection = connect()) {
            assertThatThrownBy(() -> insertJob(connection, UUID.randomUUID(), "FREELANCER"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("ck_jobs_employment_type");
        }
    }

    @Test
    void v17_keepsEveryExistingEmploymentTypeUnchanged() throws Exception {
        flywayTo("17").migrate();

        try (Connection connection = connect()) {
            for (Map.Entry<String, UUID> entry : jobIdByType.entrySet()) {
                assertThat(employmentTypeOf(connection, entry.getValue()))
                        .as("job seeded as %s", entry.getKey())
                        .isEqualTo(entry.getKey());
            }
        }
    }

    @Test
    void v17_storesFreelancerAndKeepsTemporaryDistinct() throws Exception {
        flywayTo("17").migrate();

        UUID freelancer = UUID.randomUUID();
        UUID temporary = UUID.randomUUID();
        try (Connection connection = connect()) {
            insertJob(connection, freelancer, "FREELANCER");
            insertJob(connection, temporary, "TEMPORARY");

            assertThat(employmentTypeOf(connection, freelancer)).isEqualTo("FREELANCER");
            assertThat(employmentTypeOf(connection, temporary)).isEqualTo("TEMPORARY");
        }
    }

    @Test
    void v17_stillRejectsUnknownEmploymentTypes() throws Exception {
        flywayTo("17").migrate();

        try (Connection connection = connect()) {
            for (String unknown : List.of("PERMANENT", "FREELANCE", "freelancer")) {
                assertThatThrownBy(() -> insertJob(connection, UUID.randomUUID(), unknown))
                        .as("employment type %s", unknown)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("ck_jobs_employment_type");
            }
        }
    }

    private static void insertJob(Connection connection, UUID id, String employmentType) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO jobs (id, tenant_id, title, description, status, employment_type, work_mode, "
                        + "created_by_user_id, number_of_positions, client) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE', ?, 'REMOTE', 7, 1, 'Client')")) {
            insert.setObject(1, id);
            insert.setString(2, TENANT);
            insert.setString(3, "Job " + employmentType);
            insert.setString(4, "Description " + employmentType);
            insert.setString(5, employmentType);
            insert.executeUpdate();
        }
    }

    private static String employmentTypeOf(Connection connection, UUID id) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT employment_type FROM jobs WHERE id = ?")) {
            select.setObject(1, id);
            try (ResultSet rows = select.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getString(1);
            }
        }
    }
}
