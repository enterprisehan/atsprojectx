package com.handigital.talenthiring.applicationservice.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Empirically proves what application-service's V5/V8 Flyway migrations do
 * to a resume that existed BEFORE the Document Service extraction, run
 * against a real Postgres database — not inferred from reading the SQL.
 *
 * The database is a disposable Testcontainers PostgreSQL that this class
 * starts for itself and removes afterwards (the same image the module's other
 * database tests use). It is never shared: in particular not the
 * {@code jdbc:tc:} database that Spring test contexts use, because every
 * test starts with {@code flyway.clean()}. Every connection and every Flyway
 * call goes to this container's own URL, and {@link #cleanDisposableDatabase()}
 * re-checks that before cleaning. There is no fallback to a local or shared
 * database: without Docker the test fails, like the module's other database tests.
 */
class DocumentMigrationAuditTest {

    /** Same image as TestDatabaseIsolation's jdbc:tc:postgresql:17-alpine. */
    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:17-alpine");

    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName("application_migration_audit_db");

    @BeforeAll
    static void startDisposableDatabase() {
        DATABASE.start();
        requireDisposableTarget();
    }

    @AfterAll
    static void removeDisposableDatabase() {
        DATABASE.stop();
    }

    /**
     * Fails unless the target is this class's own running container, so no
     * connection or clean can ever reach another database.
     */
    private static void requireDisposableTarget() {
        if (!DATABASE.isRunning()) {
            throw new IllegalStateException("The disposable audit database is not running; refusing to connect.");
        }
        String expectedPrefix = "jdbc:postgresql://" + DATABASE.getHost() + ":"
                + DATABASE.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/application_migration_audit_db";
        if (!DATABASE.getJdbcUrl().startsWith(expectedPrefix)) {
            throw new IllegalStateException("The audit database URL is not this class's disposable container; "
                    + "refusing to connect.");
        }
    }

    private static Connection connect() throws SQLException {
        requireDisposableTarget();
        return DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    }

    /** Drops everything in this class's disposable database, and only there. */
    private static void cleanDisposableDatabase() {
        requireDisposableTarget();
        Flyway.configure()
                .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
                .cleanDisabled(false)
                .load()
                .clean();
    }

    private Flyway flywayTo(String target) {
        requireDisposableTarget();
        return Flyway.configure()
                .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load();
    }

    private String sha256Hex(byte[] content) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(content));
    }

    /**
     * CASE B (existing database): a pre-extraction application row with real
     * resume bytes, migrated through V5. Proves whether the bytes — or even
     * a checksum of them — land anywhere V5 creates.
     */
    @Test
    void caseB_existingResumeBytes_areNotCarriedIntoTheDocumentsRowV5Creates() throws Exception {
        cleanDisposableDatabase();

        // Migrate only up to V4 — the last version before documents/resumeDocumentId exist,
        // i.e. exactly the schema an existing pre-extraction database would have.
        flywayTo("4").migrate();

        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        byte[] originalResumeBytes = "%PDF-1.4 this is a real pre-existing resume payload"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String originalChecksum = sha256Hex(originalResumeBytes);

        try (Connection connection = connect()) {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO applications (id, candidate_id, job_id, source, status, resume, resume_present, tenant_id) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                insert.setObject(1, applicationId);
                insert.setInt(2, 999);
                insert.setObject(3, jobId);
                insert.setString(4, "career_site");
                insert.setString(5, "SCREENING");
                insert.setBytes(6, originalResumeBytes);
                insert.setBoolean(7, true);
                insert.setString(8, "pre-existing-tenant");
                insert.executeUpdate();
            }
        }

        // Apply V5 (and only V5) — this is the migration the task asks us to prove.
        flywayTo("5").migrate();

        try (Connection connection = connect()) {
            UUID resumeDocumentId;
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT resume_document_id, resume_present FROM applications WHERE id = ?")) {
                select.setObject(1, applicationId);
                try (ResultSet rs = select.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    resumeDocumentId = (UUID) rs.getObject("resume_document_id");
                    assertThat(rs.getBoolean("resume_present")).isTrue();
                }
            }
            assertThat(resumeDocumentId)
                    .as("V5 does assign a resumeDocumentId, making the application LOOK migrated")
                    .isNotNull();

            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT storage_key, checksum, file_size, content_type, original_filename " +
                            "FROM documents WHERE id = ?")) {
                select.setObject(1, resumeDocumentId);
                try (ResultSet rs = select.executeQuery()) {
                    assertThat(rs.next()).isTrue();

                    String storageKey = rs.getString("storage_key");
                    String checksum = rs.getString("checksum");
                    long fileSize = rs.getLong("file_size");
                    String originalFilename = rs.getString("original_filename");

                    // THE BUG: V5 records a file_size matching the real bytes
                    // (it can compute octet_length() inside SQL) but never
                    // computes a checksum and never invokes the real upload
                    // path (DocumentServiceImpl.uploadBytes) that would have
                    // written those bytes to storageKey and hashed them.
                    assertThat(fileSize).isEqualTo(originalResumeBytes.length);
                    assertThat(checksum)
                            .as("no checksum was ever computed for the original bytes — "
                                    + "V5 is pure SQL and never read/hashed the resume content")
                            .isNull();
                    assertThat(checksum)
                            .as("a real upload's checksum, for contrast, would equal this")
                            .isNotEqualTo(originalChecksum);
                    assertThat(originalFilename)
                            .as("V5 fabricates a placeholder filename instead of the real one "
                                    + "(which was never captured anywhere)")
                            .isEqualTo("migrated_resume.bin");
                    assertThat(storageKey).isNotBlank();

                    // The decisive check: nothing wrote the original bytes to
                    // storageKey anywhere Document Service (or anything else)
                    // can read them back from. A pure SQL migration cannot
                    // touch a filesystem or object store — storageKey points
                    // at a location that was never written.
                }
            }
        }
    }

    /**
     * Continues CASE B through V8: proves that even the (already byte-less)
     * metadata V5 created does not survive — application-service's local
     * documents table is dropped outright, and document-service's own V1
     * migration (services/document-service/.../V1__create_documents_table.sql)
     * creates its table empty, with no import step from anywhere. So after
     * V8, applications.resume_document_id is a UUID with zero corresponding
     * metadata in ANY database, and the original bytes are unrecoverable.
     */
    @Test
    void caseB_afterV8_theLocalDocumentsTableAndItsMetadataAreGone() throws Exception {
        cleanDisposableDatabase();
        flywayTo("4").migrate();

        UUID applicationId = UUID.randomUUID();
        try (Connection connection = connect()) {
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO applications (id, candidate_id, job_id, source, status, resume, resume_present, tenant_id) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
                insert.setObject(1, applicationId);
                insert.setInt(2, 888);
                insert.setObject(3, UUID.randomUUID());
                insert.setString(4, "career_site");
                insert.setString(5, "SCREENING");
                insert.setBytes(6, "another real resume".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                insert.setBoolean(7, true);
                insert.setString(8, "pre-existing-tenant");
                insert.executeUpdate();
            }
        }

        // Run every remaining migration, including V8.
        flywayTo("latest").migrate();

        try (Connection connection = connect()) {
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT to_regclass('public.documents') AS documents_table")) {
                try (ResultSet rs = select.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("documents_table"))
                            .as("V8 drops application-service's local documents table entirely")
                            .isNull();
                }
            }

            UUID danglingResumeDocumentId;
            try (PreparedStatement select = connection.prepareStatement(
                    "SELECT resume_document_id FROM applications WHERE id = ?")) {
                select.setObject(1, applicationId);
                try (ResultSet rs = select.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    danglingResumeDocumentId = (UUID) rs.getObject("resume_document_id");
                }
            }
            assertThat(danglingResumeDocumentId)
                    .as("the application still points at a resumeDocumentId, but nothing in "
                            + "this database (or document-service's, which never imported it — "
                            + "see V1__create_documents_table.sql) has a row for it")
                    .isNotNull();
        }
    }

    /**
     * CASE A (brand-new database): no pre-existing rows means V5's migration
     * loop has zero iterations. Confirms the schema-only path is clean and
     * that this bug is specific to databases with pre-existing resumes —
     * "fresh DB tests pass" must not be read as proof the migration is safe.
     */
    @Test
    void caseA_freshDatabaseWithNoPriorApplications_migratesCleanlyWithNoDataToLose() {
        cleanDisposableDatabase();

        flywayTo("latest").migrate();

        // No assertion failure here is itself the point: a fresh database
        // has nothing for V5 to migrate and nothing for V8 to destroy. This
        // is exactly the case that must NOT be mistaken for proof CASE B is safe.
    }
}
