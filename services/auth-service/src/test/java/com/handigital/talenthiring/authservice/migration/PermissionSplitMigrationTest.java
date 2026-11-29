package com.handigital.talenthiring.authservice.migration;

import com.handigital.talenthiring.authservice.permissions.Modules;
import com.handigital.talenthiring.authservice.permissions.Perm;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V10 (P1 step 1) against a database at V9 holding the pre-P1 built-in roles,
 * a customised built-in Interview Panelist and custom roles. Runs on its own
 * disposable PostgreSQL container, never on a configured database.
 */
class PermissionSplitMigrationTest {

    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:17-alpine");

    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName("auth_permission_split_migration_db");

    private static final String TENANT = "tenant-migration";
    private static final String OTHER_TENANT = "tenant-other";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The pre-P1 built-in module lists (DefaultRoles before V10), plus test roles. */
    private static final Map<String, Role> SEEDED = new LinkedHashMap<>();

    static {
        seed(new Role("SYSTEM_ADMIN", List.of("dashboard", "candidates", "calendar"), true, true));
        seed(new Role("RECRUITER", List.of("dashboard", "requirements", "candidates", "add_candidate",
                "rate_cards", "profile_analysis", "analytics", "calendar", "candidate_portal", "screening",
                "hm_review"), false, true));
        seed(new Role("HIRING_MANAGER", List.of("dashboard", "requirements", "candidates", "profile_analysis",
                "analytics", "calendar", "candidate_portal", "hm_review", "jd_approval"), false, true));
        // A built-in panelist an administrator had extended with analytics.
        seed(new Role("INTERVIEW_PANELIST", List.of("dashboard", "candidates", "calendar", "candidate_portal",
                "analytics"), false, true));
        seed(new Role("CANDIDATE", List.of("candidate_portal"), false, true));
        seed(new Role("shift_lead", List.of("dashboard", "candidates", "calendar"), false, false));
        seed(new Role("custom_scheduler", List.of("dashboard", "calendar"), false, false));
        seed(new Role("custom_viewer", List.of("dashboard", "candidates"), false, false));
        // A custom role that happens to carry hm_review keeps it (Q4: custom roles preserved).
        seed(new Role("custom_reviewer", List.of("candidates", "hm_review"), false, false));
        seed(new Role("custom_reports", List.of("dashboard", "analytics"), false, false));
        // Built-in rows V5 left under their legacy names because the canonical row already existed.
        seed(new Role("interviewer", List.of("dashboard", "candidates", "calendar", "candidate_portal"),
                false, true));
        seed(new Role("recruiter", List.of("dashboard", "candidates", "calendar", "screening", "hm_review"),
                false, true));
    }

    private record Role(String name, List<String> modules, boolean admin, boolean builtin) {
    }

    private static void seed(Role role) {
        SEEDED.put(role.name(), role);
    }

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
                + DATABASE.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/auth_permission_split_migration_db";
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
    void migrateToV9AndSeedRoles() throws Exception {
        flywayTo("9").clean();
        flywayTo("9").migrate();
        try (Connection connection = connect()) {
            for (Role role : SEEDED.values()) {
                insertRole(connection, TENANT, role.name(), JSON.writeValueAsString(role.modules()), role.admin(),
                        role.builtin());
            }
            // A second tenant's built-in panelist is migrated the same way, independently.
            insertRole(connection, OTHER_TENANT, "INTERVIEW_PANELIST",
                    JSON.writeValueAsString(List.of("dashboard", "candidates", "calendar", "candidate_portal")),
                    false, true);
        }
    }

    @Test
    void customRoles_keepExactlyTheirEffectivePermissions() throws Exception {
        Map<String, Set<String>> before = effectivePermissionsBefore();
        flywayTo("10").migrate();

        for (String custom : List.of("shift_lead", "custom_scheduler", "custom_viewer", "custom_reviewer",
                "custom_reports")) {
            assertThat(effectivePermissionsAfter(TENANT, custom)).as(custom).isEqualTo(before.get(custom));
        }
    }

    @Test
    void hiringManager_keepsExactlyItsEffectivePermissions() throws Exception {
        Map<String, Set<String>> before = effectivePermissionsBefore();
        flywayTo("10").migrate();

        assertThat(effectivePermissionsAfter(TENANT, "HIRING_MANAGER")).isEqualTo(before.get("HIRING_MANAGER"));
    }

    @Test
    void builtInPanelist_losesSchedulingAndPipelineMoves_keepsViewFeedbackAndAdminAdditions() throws Exception {
        Map<String, Set<String>> before = effectivePermissionsBefore();
        flywayTo("10").migrate();

        Set<String> expected = new HashSet<>(before.get("INTERVIEW_PANELIST"));
        expected.removeAll(Set.of(Perm.INTERVIEW_SCHEDULE, Perm.CAND_MOVE));
        Set<String> after = effectivePermissionsAfter(TENANT, "INTERVIEW_PANELIST");

        assertThat(after).isEqualTo(expected);
        assertThat(after).contains(Perm.CAND_VIEW, Perm.INTERVIEW_FEEDBACK, Perm.ANALYTICS_VIEW)
                .doesNotContain(Perm.INTERVIEW_SCHEDULE, Perm.CAND_MOVE);
        assertThat(modules(TENANT, "INTERVIEW_PANELIST"))
                .containsExactlyInAnyOrder("dashboard", "candidates", "candidate_portal", "analytics",
                        "interview_feedback");
        assertThat(modules(OTHER_TENANT, "INTERVIEW_PANELIST"))
                .containsExactlyInAnyOrder("dashboard", "candidates", "candidate_portal", "interview_feedback");
    }

    @Test
    void builtInRecruiter_losesOnlyHmReview() throws Exception {
        Map<String, Set<String>> before = effectivePermissionsBefore();
        flywayTo("10").migrate();

        Set<String> expected = new HashSet<>(before.get("RECRUITER"));
        expected.remove(Perm.CAND_HM_REVIEW);
        Set<String> after = effectivePermissionsAfter(TENANT, "RECRUITER");

        assertThat(after).isEqualTo(expected);
        assertThat(after).contains(Perm.CAND_MOVE, Perm.INTERVIEW_SCHEDULE, Perm.INTERVIEW_FEEDBACK,
                Perm.CAND_SCREEN);
        assertThat(modules(TENANT, "RECRUITER")).doesNotContain("hm_review");
    }

    @Test
    void legacyNamedBuiltInRoles_areRevokedLikeTheCanonicalOnes() throws Exception {
        Map<String, Set<String>> before = effectivePermissionsBefore();
        flywayTo("10").migrate();

        Set<String> panelistExpected = new HashSet<>(before.get("interviewer"));
        panelistExpected.removeAll(Set.of(Perm.INTERVIEW_SCHEDULE, Perm.CAND_MOVE));
        assertThat(effectivePermissionsAfter(TENANT, "interviewer")).isEqualTo(panelistExpected);

        Set<String> recruiterExpected = new HashSet<>(before.get("recruiter"));
        recruiterExpected.remove(Perm.CAND_HM_REVIEW);
        assertThat(effectivePermissionsAfter(TENANT, "recruiter")).isEqualTo(recruiterExpected);
    }

    @Test
    void adminAndCandidateRoles_areNotTouched() throws Exception {
        flywayTo("10").migrate();

        assertThat(modules(TENANT, "SYSTEM_ADMIN")).containsExactly("dashboard", "candidates", "calendar");
        assertThat(modules(TENANT, "CANDIDATE")).containsExactly("candidate_portal");
    }

    @Test
    void everyChangedRowIsBackedUp_andTheBackupRestoresTheExactPreviousValues() throws Exception {
        Map<String, String> before = rawModules();
        flywayTo("10").migrate();

        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            // Every row V10 changed has a backup row holding its old value.
            Map<String, String> after = rawModules();
            for (Map.Entry<String, String> entry : before.entrySet()) {
                if (!sameModules(entry.getValue(), after.get(entry.getKey()))) {
                    assertThat(backupOf(connection, entry.getKey())).as(entry.getKey()).isEqualTo(entry.getValue());
                }
            }

            // The documented reversal (runbook) restores every row exactly.
            statement.executeUpdate("UPDATE role_defs r SET modules = b.modules_before "
                    + "FROM role_defs_v10_backup b WHERE r.id = b.role_def_id");
        }
        Map<String, String> restored = rawModules();
        for (Map.Entry<String, String> entry : before.entrySet()) {
            assertThat(sameModules(entry.getValue(), restored.get(entry.getKey()))).as(entry.getKey()).isTrue();
        }
    }

    @Test
    void malformedModules_abortTheMigrationBeforeAnyChange() throws Exception {
        try (Connection connection = connect()) {
            insertRole(connection, TENANT, "broken_role", "not json", false, false);
        }
        Map<String, String> before = rawModules();

        assertThatThrownBy(() -> flywayTo("10").migrate())
                .hasStackTraceContaining("not a JSON array");

        assertThat(rawModules()).isEqualTo(before);
        try (Connection connection = connect(); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT to_regclass('role_defs_v10_backup')")) {
            rows.next();
            assertThat(rows.getString(1)).as("no backup table left behind").isNull();
        }
    }

    // ---------------------------------------------------------------- helpers

    /**
     * The module→permission map exactly as it was before V10 (Modules at
     * d276406), frozen here so a later change to Modules cannot shift "before"
     * and "after" together and hide a regression in V10.
     */
    private static final Map<String, Set<String>> PRE_P1_MODULE_PERMS = Map.ofEntries(
            Map.entry("requirements", Set.of()),
            Map.entry("candidates", Set.of(Perm.CAND_VIEW, Perm.CAND_MOVE)),
            Map.entry("screening", Set.of(Perm.CAND_SCREEN)),
            Map.entry("hm_review", Set.of(Perm.CAND_HM_REVIEW)),
            Map.entry("jd_approval", Set.of(Perm.JOB_APPROVE)),
            Map.entry("add_candidate", Set.of(Perm.CAND_CREATE, Perm.CAND_EDIT, Perm.BULK_MANAGE)),
            Map.entry("rate_cards", Set.of(Perm.RATECARD_VIEW, Perm.RATECARD_MANAGE, Perm.CAND_VIEW,
                    Perm.OFFER_VIEW, Perm.OFFER_MANAGE, Perm.CAND_NEGOTIATE)),
            Map.entry("profile_analysis", Set.of(Perm.CAND_VIEW, Perm.CAND_CREATE)),
            Map.entry("analytics", Set.of(Perm.ANALYTICS_VIEW)),
            Map.entry("calendar", Set.of(Perm.INTERVIEW_SCHEDULE, Perm.INTERVIEW_FEEDBACK)),
            Map.entry("users", Set.of(Perm.USER_MANAGE)),
            Map.entry("audit", Set.of(Perm.AUDIT_VIEW)),
            Map.entry("candidate_portal", Set.of(Perm.CAND_PORTAL_VIEW)));

    /** Permissions each seeded role had before V10, under the frozen pre-P1 map. */
    private static Map<String, Set<String>> effectivePermissionsBefore() {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        for (Role role : SEEDED.values()) {
            Set<String> perms = new HashSet<>();
            if (role.admin()) {
                perms.addAll(Perm.ALL);
            } else {
                for (String module : role.modules()) {
                    perms.addAll(PRE_P1_MODULE_PERMS.getOrDefault(module, Set.of()));
                }
            }
            result.put(role.name(), perms);
        }
        return result;
    }

    private static Set<String> effectivePermissionsAfter(String tenant, String role) throws Exception {
        return Modules.derivePermissions(modules(tenant, role), SEEDED.get(role).admin());
    }

    private static List<String> modules(String tenant, String role) throws Exception {
        try (Connection connection = connect();
             PreparedStatement select = connection.prepareStatement(
                     "SELECT modules FROM role_defs WHERE tenant_id = ? AND name = ?")) {
            select.setString(1, tenant);
            select.setString(2, role);
            try (ResultSet rows = select.executeQuery()) {
                assertThat(rows.next()).as(tenant + "/" + role).isTrue();
                return Arrays.asList(JSON.readValue(rows.getString(1), String[].class));
            }
        }
    }

    /** tenant/name → raw modules text, for every row. */
    private static Map<String, String> rawModules() throws SQLException {
        Map<String, String> result = new LinkedHashMap<>();
        try (Connection connection = connect(); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT tenant_id, name, modules FROM role_defs ORDER BY id")) {
            while (rows.next()) {
                result.put(rows.getString(1) + "/" + rows.getString(2), rows.getString(3));
            }
        }
        return result;
    }

    private static String backupOf(Connection connection, String tenantAndName) throws SQLException {
        String[] parts = tenantAndName.split("/", 2);
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT modules_before FROM role_defs_v10_backup WHERE tenant_id = ? AND name = ?")) {
            select.setString(1, parts[0]);
            select.setString(2, parts[1]);
            try (ResultSet rows = select.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        }
    }

    private static boolean sameModules(String left, String right) {
        Set<String> a = new HashSet<>(Arrays.asList(JSON.readValue(left, String[].class)));
        Set<String> b = new HashSet<>(Arrays.asList(JSON.readValue(right, String[].class)));
        return a.equals(b);
    }

    private static void insertRole(Connection connection, String tenant, String name, String modulesJson,
                                   boolean admin, boolean builtin) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO role_defs (tenant_id, name, label, modules, is_admin, is_builtin) "
                        + "VALUES (?, ?, ?, ?, ?, ?)")) {
            insert.setString(1, tenant);
            insert.setString(2, name);
            insert.setString(3, name);
            insert.setString(4, modulesJson);
            insert.setBoolean(5, admin);
            insert.setBoolean(6, builtin);
            insert.executeUpdate();
        }
    }
}
