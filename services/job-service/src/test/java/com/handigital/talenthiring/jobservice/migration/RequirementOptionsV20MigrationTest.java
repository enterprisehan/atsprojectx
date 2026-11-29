package com.handigital.talenthiring.jobservice.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V20 against a database at V19 with one tenant whose options were already
 * provisioned and partly edited by an admin. New categories arrive, seeded
 * pricing models gain allowsMilestones only where missing, and nothing an admin
 * set, no job and no history row is changed. Runs on its own disposable
 * PostgreSQL container, never on a configured database.
 *
 * <p>PostgreSQL 17 here (the test suite's version); {@link RequirementOptionsV20MigrationPg16Test}
 * runs every test again on PostgreSQL 16, the version of the local deployment.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RequirementOptionsV20MigrationTest {

    private static final String V20_SCRIPT =
            "/db/migration/V20__requirement_reference_options_and_milestone_rules.sql";

    private PostgreSQLContainer DATABASE;

    /** The PostgreSQL image of the disposable container. */
    protected String image() {
        return "postgres:17-alpine";
    }

    private static final String TENANT = "tenant-v20";

    @BeforeAll
    void start() {
        DATABASE = new PostgreSQLContainer(DockerImageName.parse(image())).withDatabaseName("job_v20_migration_db");
        DATABASE.start();
        requireDisposableTarget();
    }

    @AfterAll
    void stop() {
        DATABASE.stop();
    }

    private void requireDisposableTarget() {
        String expected = "jdbc:postgresql://" + DATABASE.getHost() + ":"
                + DATABASE.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT) + "/job_v20_migration_db";
        if (!DATABASE.isRunning() || !DATABASE.getJdbcUrl().startsWith(expected)) {
            throw new IllegalStateException("Not this class's disposable container; refusing to connect.");
        }
    }

    private Connection connect() throws SQLException {
        requireDisposableTarget();
        return DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    }

    private Flyway flywayTo(String target) {
        requireDisposableTarget();
        return Flyway.configure()
                .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
                .locations("classpath:db/migration").cleanDisabled(false).target(target).load();
    }

    private void exec(String sql) throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private List<String> strings(String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    @BeforeEach
    void atV19WithAnEditedTenant() throws Exception {
        flywayTo("19").clean();
        flywayTo("19").migrate();
        exec("insert into jobs (id, tenant_id, title, description, status, employment_type, work_mode, location,"
                + " number_of_positions, created_by_user_id, client, notice_period, shift_timings)"
                + " values ('11111111-1111-1111-1111-111111111111', '" + TENANT + "', 'Engineer', 'Build things',"
                + " 'ACTIVE', 'FULL_TIME', 'ONSITE', 'Chennai', 1, 1, 'HAN', 'Two weeks', 'Night shift')");
        // Provisioned exactly as the service does after V19.
        exec("insert into job_options (id, tenant_id, category_code, code, label, description, sort_order,"
                + " system_default, attributes) select gen_random_uuid(), '" + TENANT + "', category_code, code, label,"
                + " description, sort_order, true, attributes from job_option_templates");
        // An admin already chose: fixed price does NOT take milestones.
        exec("update job_options set attributes = attributes || '{\"allowsMilestones\": false}'::jsonb"
                + " where tenant_id = '" + TENANT + "' and code = 'FIXED_PRICE'");
        // An admin-created model, and a renamed default.
        exec("insert into job_options (id, tenant_id, category_code, code, label, sort_order, system_default, attributes)"
                + " values (gen_random_uuid(), '" + TENANT + "', 'PRICING_MODEL', 'DAY_RATE', 'Day rate', 9, false,"
                + " '{\"budgetUnit\": \"DAY\"}')");
        exec("update job_options set label = 'Per hour' where tenant_id = '" + TENANT + "' and code = 'HOURLY'");
    }

    @Test
    void addsTheNewCategoriesForExistingTenants_withTheFormerFormValues() throws Exception {
        flywayTo("20").migrate();

        assertThat(strings("select code from job_option_categories order by sort_order")).containsExactly(
                "PRICING_MODEL", "PAYMENT_BASIS", "ENGAGEMENT_TYPE", "AVAILABILITY", "CURRENCY", "NOTICE_PERIOD",
                "SHIFT_TIMING");
        assertThat(strings("select code || ':' || (attributes->>'symbol') from job_options where tenant_id = '"
                + TENANT + "' and category_code = 'CURRENCY' order by sort_order"))
                .containsExactly("INR:₹", "USD:$", "GBP:£", "EUR:€");
        assertThat(strings("select label from job_options where tenant_id = '" + TENANT
                + "' and category_code = 'NOTICE_PERIOD' order by sort_order"))
                .containsExactly("Immediate", "15 Days", "30 Days", "45 Days", "60 Days", "90 Days");
        // The form's former defaults: 30 Days for experienced hires, Immediate for freshers / interns.
        assertThat(strings("select code from job_options where tenant_id = '" + TENANT
                + "' and category_code = 'NOTICE_PERIOD' and (attributes->>'defaultForExperienced')::boolean"))
                .containsExactly("DAYS_30");
        assertThat(strings("select code from job_options where tenant_id = '" + TENANT
                + "' and category_code = 'NOTICE_PERIOD' and (attributes->>'defaultForFreshers')::boolean"))
                .containsExactly("IMMEDIATE");
        assertThat(strings("select count(*) from job_options where tenant_id = '" + TENANT
                + "' and category_code = 'SHIFT_TIMING'")).containsExactly("5");
        assertThat(strings("select code from job_option_categories where code = 'DEPARTMENT'")).isEmpty();
    }

    @Test
    void allowsMilestones_isAddedOnlyWhereMissing_andAdminChoicesAreKept() throws Exception {
        flywayTo("20").migrate();

        assertThat(strings("select code || '=' || coalesce(attributes->>'allowsMilestones', 'absent') || ':' || label"
                + " from job_options where tenant_id = '" + TENANT + "' and category_code = 'PRICING_MODEL'"
                + " order by sort_order, code")).containsExactly(
                "HOURLY=false:Per hour",
                "FIXED_PRICE=false:Fixed price",   // the admin's explicit false is kept
                "MILESTONE=true:Milestone-based",
                "RETAINER=false:Retainer",
                "DAY_RATE=absent:Day rate");       // admin-created: untouched
        assertThat(strings("select attribute_schema->'allowsMilestones'->>'type' from job_option_categories"
                + " where code = 'PRICING_MODEL'")).containsExactly("boolean");
    }

    @Test
    void existingJobsKeepTheirFreeTextValues() throws Exception {
        flywayTo("20").migrate();
        assertThat(strings("select notice_period || '|' || shift_timings || '|' || employment_type || '|' || work_mode"
                + " from jobs where tenant_id = '" + TENANT + "'"))
                .containsExactly("Two weeks|Night shift|FULL_TIME|ONSITE");
    }

    // ------------------------------------------------------------------ helpers

    private String one(String sql) throws SQLException {
        List<String> rows = strings(sql);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    /** md5 of every row of every table except Flyway's history, by table. */
    private Map<String, String> tableDigests() throws SQLException {
        Map<String, String> out = new LinkedHashMap<>();
        for (String table : strings("select table_name from information_schema.tables where table_schema = 'public'"
                + " and table_type = 'BASE TABLE' and table_name not in ('flyway_schema_history')"
                + " and table_name not like 'snap\\_%' order by table_name")) {
            out.put(table, one("select coalesce(md5(string_agg(t::text, '|' order by t::text)), 'empty') from "
                    + table + " t"));
        }
        return out;
    }

    private static String v20Script() throws IOException {
        try (InputStream in = RequirementOptionsV20MigrationTest.class.getResourceAsStream(V20_SCRIPT)) {
            assertThat(in).as(V20_SCRIPT).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------------ PostgreSQL 16 / 17 contract

    @Test
    void runsOnTheExpectedPostgresMajorVersion() throws Exception {
        String expected = image().replaceAll("^postgres:(\\d+).*$", "$1");
        assertThat(one("show server_version")).startsWith(expected + ".");
    }

    @Test
    void seedsExactlyTheNewCategoriesAndOptions() throws Exception {
        flywayTo("20").migrate();

        assertThat(strings("select code || '|' || selection || '|' || required_for_freelancer || '|' || sort_order"
                + " from job_option_categories where code in ('CURRENCY', 'NOTICE_PERIOD', 'SHIFT_TIMING')"
                + " order by sort_order")).containsExactly(
                "CURRENCY|SINGLE|false|5", "NOTICE_PERIOD|SINGLE|false|6", "SHIFT_TIMING|SINGLE|false|7");
        assertThat(strings("select key || '=' || (value ->> 'type') || ':' || coalesce(value ->> 'exclusive', '-')"
                + " from job_option_categories, jsonb_each(attribute_schema) where code = 'NOTICE_PERIOD'"
                + " order by key")).containsExactly(
                "defaultForExperienced=boolean:true", "defaultForFreshers=boolean:true");

        assertThat(strings("select category_code || ':' || code || ':' || label || ':' || attributes::text"
                + " || ':' || system_default || ':' || active || ':' || version from job_options"
                + " where tenant_id = '" + TENANT + "' and category_code in ('CURRENCY', 'NOTICE_PERIOD',"
                + " 'SHIFT_TIMING') order by category_code, sort_order")).containsExactly(
                "CURRENCY:INR:INR:{\"symbol\": \"₹\"}:true:true:0",
                "CURRENCY:USD:USD:{\"symbol\": \"$\"}:true:true:0",
                "CURRENCY:GBP:GBP:{\"symbol\": \"£\"}:true:true:0",
                "CURRENCY:EUR:EUR:{\"symbol\": \"€\"}:true:true:0",
                "NOTICE_PERIOD:IMMEDIATE:Immediate:{\"defaultForFreshers\": true}:true:true:0",
                "NOTICE_PERIOD:DAYS_15:15 Days:{}:true:true:0",
                "NOTICE_PERIOD:DAYS_30:30 Days:{\"defaultForExperienced\": true}:true:true:0",
                "NOTICE_PERIOD:DAYS_45:45 Days:{}:true:true:0",
                "NOTICE_PERIOD:DAYS_60:60 Days:{}:true:true:0",
                "NOTICE_PERIOD:DAYS_90:90 Days:{}:true:true:0",
                "SHIFT_TIMING:GENERAL_0930:General Shift (9:30 AM - 6:30 PM IST):{}:true:true:0",
                "SHIFT_TIMING:GENERAL_1000:General Shift (10:00 AM - 7:00 PM IST):{}:true:true:0",
                "SHIFT_TIMING:UK_SHIFT:UK Shift (1:00 PM - 10:00 PM IST):{}:true:true:0",
                "SHIFT_TIMING:US_SHIFT:US Shift (6:30 PM - 3:30 AM IST):{}:true:true:0",
                "SHIFT_TIMING:ROTATIONAL:Rotational Shift:{}:true:true:0");
        // The templates new tenants are provisioned from carry the same values.
        assertThat(one("select count(*) from job_option_templates"
                + " where category_code in ('CURRENCY', 'NOTICE_PERIOD', 'SHIFT_TIMING')")).isEqualTo("15");
    }

    @Test
    void noticeDefaults_areOnePerTenant_andTheDatabaseRefusesASecond() throws Exception {
        flywayTo("20").migrate();
        assertThat(strings("select indexname from pg_indexes where tablename = 'job_options'"
                + " and indexname like 'uq_job_options_notice_default_%' order by indexname"))
                .containsExactly("uq_job_options_notice_default_experienced", "uq_job_options_notice_default_freshers");

        for (String key : List.of("defaultForExperienced", "defaultForFreshers")) {
            org.junit.jupiter.api.Assertions.assertThrows(SQLException.class, () -> exec(
                    "update job_options set attributes = attributes || '{\"" + key + "\": true}'::jsonb"
                            + " where tenant_id = '" + TENANT + "' and code = 'DAYS_45'"));
        }
        // Moving a default (clear, then set) is allowed, and another tenant is independent.
        exec("update job_options set attributes = attributes - 'defaultForExperienced'"
                + " where tenant_id = '" + TENANT + "' and code = 'DAYS_30'");
        exec("update job_options set attributes = attributes || '{\"defaultForExperienced\": true}'::jsonb"
                + " where tenant_id = '" + TENANT + "' and code = 'DAYS_45'");
        exec("insert into job_options (id, tenant_id, category_code, code, label, sort_order, system_default,"
                + " attributes) values (gen_random_uuid(), 'tenant-other', 'NOTICE_PERIOD', 'DAYS_45', '45 Days', 4,"
                + " true, '{\"defaultForExperienced\": true}')");
        assertThat(strings("select tenant_id || ':' || code from job_options where category_code = 'NOTICE_PERIOD'"
                + " and attributes ->> 'defaultForExperienced' = 'true' order by tenant_id"))
                .containsExactly("tenant-other:DAYS_45", TENANT + ":DAYS_45");
    }

    @Test
    void allowsMilestones_rules_areSeededOnTheTemplatesForNewTenants() throws Exception {
        flywayTo("20").migrate();
        assertThat(strings("select code || '=' || (attributes ->> 'allowsMilestones') || '/'"
                + " || (attributes ->> 'requiresMilestones') from job_option_templates"
                + " where category_code = 'PRICING_MODEL' order by sort_order")).containsExactly(
                "HOURLY=false/false", "FIXED_PRICE=true/false", "MILESTONE=true/true", "RETAINER=false/false");
        assertThat(one("select attribute_schema -> 'allowsMilestones' ->> 'behavioural' from job_option_categories"
                + " where code = 'PRICING_MODEL'")).isEqualTo("true");
    }

    @Test
    void runningV20Twice_changesNothing() throws Exception {
        flywayTo("20").migrate();
        Map<String, String> once = tableDigests();
        List<String> history = strings("select version || ':' || checksum || ':' || success"
                + " from flyway_schema_history order by installed_rank");

        // Flyway: a second migrate is a no-op.
        assertThat(flywayTo("20").migrate().migrationsExecuted).isZero();
        // The script itself, executed again in full: still no change anywhere.
        exec(v20Script());

        assertThat(tableDigests()).isEqualTo(once);
        assertThat(strings("select version || ':' || checksum || ':' || success"
                + " from flyway_schema_history order by installed_rank")).isEqualTo(history);
    }

    @Test
    void existingRecordsAreUnchanged_exceptTheDocumentedAllowsMilestonesAddition() throws Exception {
        Map<String, String> before = tableDigests();
        exec("create table snap_options as select * from job_options");
        flywayTo("20").migrate();
        Map<String, String> after = tableDigests();

        // Every table other than the option store is byte-for-byte the same: jobs, versions, history, outbox.
        for (String table : before.keySet()) {
            if (!List.of("job_options", "job_option_categories", "job_option_templates").contains(table)) {
                assertThat(after.get(table)).as(table).isEqualTo(before.get(table));
            }
        }
        // Pre-existing options keep their id, code, label, active flag and attributes...
        assertThat(one("select count(*) from snap_options s join job_options o using (id)"
                + " where (o.tenant_id, o.category_code, o.code, o.label, o.active, o.sort_order, o.system_default)"
                + " is distinct from (s.tenant_id, s.category_code, s.code, s.label, s.active, s.sort_order,"
                + " s.system_default)")).isEqualTo("0");
        assertThat(one("select count(*) from snap_options")).isEqualTo(
                one("select count(*) from snap_options s join job_options o using (id)"));
        // ...except seeded pricing models that lacked allowsMilestones: only that key added, version + 1.
        assertThat(strings("select o.code || ':' || (o.version - s.version) from snap_options s join job_options o"
                + " using (id) where o.attributes is distinct from s.attributes order by o.code"))
                .containsExactly("HOURLY:1", "MILESTONE:1", "RETAINER:1");
        assertThat(one("select count(*) from snap_options s join job_options o using (id)"
                + " where (o.attributes - 'allowsMilestones') is distinct from (s.attributes - 'allowsMilestones')"))
                .isEqualTo("0");
        assertThat(one("select count(*) from snap_options s join job_options o using (id)"
                + " where o.attributes = s.attributes and o.version <> s.version")).isEqualTo("0");
    }
}
