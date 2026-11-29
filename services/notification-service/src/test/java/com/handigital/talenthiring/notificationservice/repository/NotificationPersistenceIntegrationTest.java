package com.handigital.talenthiring.notificationservice.repository;

import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.entity.NotificationStatus;
import com.handigital.talenthiring.notificationservice.entity.RecipientType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.Attribute;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Persistence round-trips against the Testcontainers PostgreSQL database
 * (TestDatabaseIsolation), migrated by the real Flyway V1 and validated by
 * Hibernate ddl-auto=validate on context start. Each test rolls back.
 *
 * The database only enforces the idempotency key's uniqueness; telling an
 * idempotent repeat from a conflicting one (request_fingerprint) is the intake
 * service's job in the next step.
 */
@SpringBootTest
@Transactional
class NotificationPersistenceIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String OFFER_SERVICE = "offer-service";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime OCCURRED_AT = OffsetDateTime.of(2026, 10, 7, 9, 15, 30, 123456000, IST);
    private static final String FINGERPRINT = "a".repeat(64);

    private static final String VARIABLES = """
            {"candidateName": "Test Candidate", "templateVersion": "v1"}""";
    private static final String SECURE_LINKS = """
            {"review": {"resolver": "offer-service", "linkRef": "opaque-reference-123"}}""";

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Flyway flyway;

    @Autowired
    private Environment environment;

    // ================================================== database / migration

    @Test
    void runsAgainstTestcontainersPostgres17_neverLocalNotificationDb() {
        String url = environment.getProperty("spring.datasource.url");
        assertTrue(url.startsWith("jdbc:tc:postgresql:17-alpine:///notification_test_db"), url);

        assertEquals("notification_test_db", jdbcTemplate.queryForObject("select current_database()", String.class));
        assertEquals(17, jdbcTemplate.queryForObject("show server_version_num", Integer.class) / 10000);
    }

    @Test
    void flywayAppliesV1ThenV2ThenV3() {
        MigrationInfo[] applied = flyway.info().applied();

        assertEquals(3, applied.length);
        assertEquals("1", applied[0].getVersion().getVersion());
        assertEquals("create notifications", applied[0].getDescription());
        assertEquals("2", applied[1].getVersion().getVersion());
        assertEquals("create delivery attempts", applied[1].getDescription());
        assertEquals("3", applied[2].getVersion().getVersion());
        assertEquals("notification delivery retry", applied[2].getDescription());
        for (MigrationInfo migration : applied) {
            assertTrue(migration.getState().isApplied(), migration.getDescription());
        }
    }

    @Test
    void notificationsAndDeliveryAttempts_areTheOnlyBusinessTables() {
        List<String> tables = jdbcTemplate.queryForList("""
                select table_name from information_schema.tables
                where table_schema = 'public' and table_type = 'BASE TABLE'
                order by table_name""", String.class);

        assertEquals(List.of("delivery_attempts", "flyway_schema_history", "notifications"), tables);
    }

    @Test
    void hibernateValidatesTheFlywaySchema_andTheEntityHasNoRelationships() {
        // The context only starts if ddl-auto=validate accepted V1.
        assertEquals("validate", environment.getProperty("spring.jpa.hibernate.ddl-auto"));
        assertTrue(entityManager.getMetamodel().entity(Notification.class).getAttributes().stream()
                .noneMatch(Attribute::isAssociation));
    }

    // ================================================================ schema

    @Test
    void columnTypes_matchTheDesign() {
        Map<String, String> types = jdbcTemplate.queryForList("""
                        select column_name, data_type from information_schema.columns
                        where table_name = 'notifications'""").stream()
                .collect(Collectors.toMap(r -> (String) r.get("column_name"), r -> (String) r.get("data_type")));

        assertEquals("uuid", types.get("id"));
        assertEquals("uuid", types.get("source_event_id"));
        assertEquals("jsonb", types.get("variables"));
        assertEquals("jsonb", types.get("secure_links"));
        assertEquals("timestamp with time zone", types.get("occurred_at"));
        assertEquals("timestamp with time zone", types.get("created_at"));
        assertEquals("timestamp with time zone", types.get("updated_at"));
        assertEquals("integer", types.get("template_version"));
        assertEquals("timestamp with time zone", types.get("next_attempt_at"));
        assertEquals(19, types.size());
    }

    @Test
    void nullability_matchesTheDesign() {
        Set<String> nullable = Set.copyOf(jdbcTemplate.queryForList("""
                select column_name from information_schema.columns
                where table_name = 'notifications' and is_nullable = 'YES'""", String.class));

        assertEquals(Set.of("template_version", "recipient_name", "secure_links", "correlation_id"), nullable);
    }

    @Test
    void idempotencyUniqueConstraint_coversExactlyTheSixIdentityColumns() {
        List<String> columns = jdbcTemplate.queryForList("""
                select a.attname
                from pg_constraint c
                join lateral unnest(c.conkey) with ordinality as k(attnum, position) on true
                join pg_attribute a on a.attrelid = c.conrelid and a.attnum = k.attnum
                where c.conname = 'uq_notifications_idempotency' and c.contype = 'u'
                order by k.position""", String.class);

        assertEquals(List.of("tenant_id", "source_service", "source_event_id",
                "notification_type", "recipient_type", "recipient_id"), columns);
    }

    @Test
    void checkConstraints_areAllPresent() {
        Set<String> checks = Set.copyOf(jdbcTemplate.queryForList("""
                select conname from pg_constraint
                where conrelid = 'notifications'::regclass and contype = 'c'""", String.class));

        assertEquals(Set.of(
                "ck_notifications_tenant_not_blank",
                "ck_notifications_source_service_not_blank",
                "ck_notifications_notification_type_not_blank",
                "ck_notifications_template_version_positive",
                "ck_notifications_recipient_type",
                "ck_notifications_recipient_id_not_blank",
                "ck_notifications_recipient_email_not_blank",
                "ck_notifications_recipient_name_not_blank",
                "ck_notifications_status",
                "ck_notifications_request_fingerprint_not_blank"), checks);
    }

    @Test
    void noForeignKeys() {
        assertEquals(0, jdbcTemplate.queryForObject(
                "select count(*) from pg_constraint where contype = 'f'", Integer.class));
    }

    @Test
    void indexes_matchTheDesign() {
        Set<String> indexes = Set.copyOf(jdbcTemplate.queryForList(
                "select indexname from pg_indexes where tablename = 'notifications'", String.class));

        assertEquals(Set.of("notifications_pkey", "uq_notifications_idempotency",
                "ix_notifications_tenant_created_at", "ix_notifications_tenant_status_created_at",
                "ix_notifications_tenant_recipient", "ix_notifications_status_created_at",
                "ix_notifications_queued_due", "ix_notifications_processing_claimed"), indexes);
    }

    @Test
    void retryIndexes_arePartialOnTheStatusTheyServe() {
        String queuedDue = indexDefinition("ix_notifications_queued_due");
        assertTrue(queuedDue.endsWith("(next_attempt_at, created_at) WHERE ((status)::text = 'QUEUED'::text)"), queuedDue);
        String processing = indexDefinition("ix_notifications_processing_claimed");
        assertTrue(processing.endsWith("(updated_at) WHERE ((status)::text = 'PROCESSING'::text)"), processing);
    }

    @Test
    void nextAttemptAt_isRequired_andDefaultsToTheInsertTime() {
        assertEquals("CURRENT_TIMESTAMP", jdbcTemplate.queryForObject(
                "select upper(column_default) from information_schema.columns "
                        + "where table_name = 'notifications' and column_name = 'next_attempt_at'", String.class));
    }

    private String indexDefinition(String name) {
        return jdbcTemplate.queryForObject("select indexdef from pg_indexes where indexname = ?", String.class, name);
    }

    @Test
    void enumsMatchTheDatabaseCheckConstraintsExactly() {
        assertEquals(List.of("QUEUED", "PROCESSING", "SENT", "FAILED"),
                Arrays.stream(NotificationStatus.values()).map(Enum::name).toList());
        assertEquals(List.of("CANDIDATE", "USER"), Arrays.stream(RecipientType.values()).map(Enum::name).toList());
    }

    // ===================================================== insert / read back

    @Test
    void insertAndReadBack_everyFieldPersists() {
        UUID eventId = UUID.randomUUID();
        Notification saved = notificationRepository.saveAndFlush(new Notification(
                TENANT_A, OFFER_SERVICE, eventId, "OFFER_REVIEW_LINK", 2,
                RecipientType.CANDIDATE, "501", "candidate@example.com", "Test Candidate",
                VARIABLES, SECURE_LINKS, "corr-123", OCCURRED_AT, FINGERPRINT));
        entityManager.clear();

        Notification found = notificationRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();

        assertNotNull(found.getId());
        assertEquals(saved.getId(), jdbcTemplate.queryForObject(
                "select id from notifications where id = ?", UUID.class, saved.getId()));
        assertEquals(TENANT_A, found.getTenantId());
        assertEquals(OFFER_SERVICE, found.getSourceService());
        assertEquals(eventId, found.getSourceEventId());
        assertEquals("OFFER_REVIEW_LINK", found.getNotificationType());
        assertEquals(2, found.getTemplateVersion());
        assertEquals(RecipientType.CANDIDATE, found.getRecipientType());
        assertEquals("501", found.getRecipientId());
        assertEquals("candidate@example.com", found.getRecipientEmail());
        assertEquals("Test Candidate", found.getRecipientName());
        assertEquals(NotificationStatus.QUEUED, found.getStatus());
        assertEquals("corr-123", found.getCorrelationId());
        assertTrue(OCCURRED_AT.isEqual(found.getOccurredAt()));
        assertEquals(FINGERPRINT, found.getRequestFingerprint());
        assertNotNull(found.getCreatedAt());
        assertNotNull(found.getUpdatedAt());
        assertTrue(found.getNextAttemptAt().isEqual(found.getCreatedAt()), "a new notification is due at once");
        assertTrue(notificationRepository.existsByTenantIdAndId(TENANT_A, saved.getId()));
    }

    @Test
    void nextAttemptAt_persistsAScheduledRetry() {
        Notification saved = notificationRepository.saveAndFlush(newNotification());
        jdbcTemplate.update("update notifications set status = 'PROCESSING' where id = ?", saved.getId());
        entityManager.clear();
        Notification processing = notificationRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();
        OffsetDateTime retryAt = OffsetDateTime.of(2026, 10, 8, 10, 0, 30, 0, IST);

        processing.scheduleRetry(retryAt);
        notificationRepository.saveAndFlush(processing);
        entityManager.clear();

        Notification found = notificationRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();
        assertEquals(NotificationStatus.QUEUED, found.getStatus());
        assertTrue(retryAt.isEqual(found.getNextAttemptAt()));
        assertTrue(retryAt.isEqual(jdbcTemplate.queryForObject(
                "select next_attempt_at from notifications where id = ?", OffsetDateTime.class, saved.getId())));
    }

    @Test
    void scheduleRetry_isOnlyForAClaimedNotification() {
        Notification queued = newNotification();
        assertThrows(IllegalStateException.class, () -> queued.scheduleRetry(OffsetDateTime.now()));
    }

    @Test
    void rowWrittenWithoutNextAttemptAt_staysCompatible_andIsDueAtInsertTime() {
        // Shaped as before V3: insertRow never names next_attempt_at.
        UUID id = UUID.randomUUID();
        insertRow("id", id);

        OffsetDateTime nextAttemptAt = jdbcTemplate.queryForObject(
                "select next_attempt_at from notifications where id = ?", OffsetDateTime.class, id);
        assertNotNull(nextAttemptAt);
        assertFalse(nextAttemptAt.isAfter(OffsetDateTime.now().plusSeconds(5)));
        Notification found = notificationRepository.findByTenantIdAndId(TENANT_A, id).orElseThrow();
        assertEquals(NotificationStatus.QUEUED, found.getStatus());
        assertTrue(nextAttemptAt.isEqual(found.getNextAttemptAt()));
    }

    private Notification newNotification() {
        return new Notification(TENANT_A, OFFER_SERVICE, UUID.randomUUID(), "OFFER_REVIEW_LINK", 1,
                RecipientType.CANDIDATE, "501", "candidate@example.com", "Test Candidate",
                VARIABLES, SECURE_LINKS, "corr-123", OCCURRED_AT, FINGERPRINT);
    }

    @ParameterizedTest
    @EnumSource(RecipientType.class)
    void everyRecipientType_persistsAsItsName(RecipientType type) {
        Notification saved = notificationRepository.saveAndFlush(notification(TENANT_A, UUID.randomUUID(), type, "7"));

        assertEquals(type.name(), rawColumn("recipient_type", saved.getId()));
        assertEquals("QUEUED", rawColumn("status", saved.getId()));
    }

    @Test
    void optionalFields_mayBeNull() {
        Notification saved = notificationRepository.saveAndFlush(new Notification(
                TENANT_A, OFFER_SERVICE, UUID.randomUUID(), "OFFER_REVIEW_LINK", null,
                RecipientType.USER, "9", "user@example.com", null,
                "{}", null, null, OCCURRED_AT, FINGERPRINT));
        entityManager.clear();

        Notification found = notificationRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();
        assertNull(found.getTemplateVersion());
        assertNull(found.getRecipientName());
        assertNull(found.getSecureLinks());
        assertNull(found.getCorrelationId());
        assertNull(rawColumn("secure_links", saved.getId()));
    }

    @Test
    void occurredAt_preservesTheInstant() {
        Notification saved = notificationRepository.saveAndFlush(
                notification(TENANT_A, UUID.randomUUID(), RecipientType.CANDIDATE, "501"));

        assertEquals("2026-10-07 03:45:30.123456", jdbcTemplate.queryForObject(
                "select to_char(occurred_at at time zone 'UTC', 'YYYY-MM-DD HH24:MI:SS.US') from notifications where id = ?",
                String.class, saved.getId()));
    }

    // ================================================================= JSONB

    @Test
    void variablesAndSecureLinks_roundTripAsSeparateJsonbDocuments() {
        Notification saved = notificationRepository.saveAndFlush(
                notification(TENANT_A, UUID.randomUUID(), RecipientType.CANDIDATE, "501"));
        entityManager.clear();

        // Semantic jsonb equality: each column holds exactly its own document.
        assertTrue(jdbcTemplate.queryForObject(
                "select variables = ?::jsonb and secure_links = ?::jsonb from notifications where id = ?",
                Boolean.class, VARIABLES, SECURE_LINKS, saved.getId()));
        assertEquals("Test Candidate", jdbcTemplate.queryForObject(
                "select variables ->> 'candidateName' from notifications where id = ?", String.class, saved.getId()));
        assertEquals("opaque-reference-123", jdbcTemplate.queryForObject(
                "select secure_links -> 'review' ->> 'linkRef' from notifications where id = ?",
                String.class, saved.getId()));
        assertNull(jdbcTemplate.queryForObject(
                "select variables -> 'review' from notifications where id = ?", String.class, saved.getId()));
        assertNull(jdbcTemplate.queryForObject(
                "select secure_links -> 'candidateName' from notifications where id = ?", String.class, saved.getId()));

        Notification found = notificationRepository.findByTenantIdAndId(TENANT_A, saved.getId()).orElseThrow();
        assertTrue(jdbcTemplate.queryForObject("select ?::jsonb = ?::jsonb and ?::jsonb = ?::jsonb", Boolean.class,
                found.getVariables(), VARIABLES, found.getSecureLinks(), SECURE_LINKS));
    }

    // ======================================================= tenant scoping

    @Test
    void otherTenant_cannotReadOrSeeTheNotification() {
        Notification saved = notificationRepository.saveAndFlush(
                notification(TENANT_A, UUID.randomUUID(), RecipientType.CANDIDATE, "501"));

        assertTrue(notificationRepository.findByTenantIdAndId(TENANT_B, saved.getId()).isEmpty());
        assertFalse(notificationRepository.existsByTenantIdAndId(TENANT_B, saved.getId()));
        assertFalse(notificationRepository.existsByTenantIdAndId(TENANT_A, UUID.randomUUID()));
    }

    // ============================================================ idempotency

    @Test
    void idempotencyLookup_findsTheRowByItsSixPartIdentity() {
        UUID eventId = UUID.randomUUID();
        Notification saved = notificationRepository.saveAndFlush(
                notification(TENANT_A, eventId, RecipientType.CANDIDATE, "501"));

        assertEquals(saved.getId(), notificationRepository.findByIdempotencyKey(TENANT_A, OFFER_SERVICE, eventId,
                "OFFER_REVIEW_LINK", RecipientType.CANDIDATE, "501").orElseThrow().getId());
    }

    @Test
    void idempotencyLookup_missesWhenAnyIdentityPartDiffers() {
        UUID eventId = UUID.randomUUID();
        notificationRepository.saveAndFlush(notification(TENANT_A, eventId, RecipientType.CANDIDATE, "501"));

        assertTrue(notificationRepository.findByIdempotencyKey(TENANT_B, OFFER_SERVICE, eventId,
                "OFFER_REVIEW_LINK", RecipientType.CANDIDATE, "501").isEmpty());
        assertTrue(notificationRepository.findByIdempotencyKey(TENANT_A, "application-service", eventId,
                "OFFER_REVIEW_LINK", RecipientType.CANDIDATE, "501").isEmpty());
        assertTrue(notificationRepository.findByIdempotencyKey(TENANT_A, OFFER_SERVICE, UUID.randomUUID(),
                "OFFER_REVIEW_LINK", RecipientType.CANDIDATE, "501").isEmpty());
        assertTrue(notificationRepository.findByIdempotencyKey(TENANT_A, OFFER_SERVICE, eventId,
                "OFFER_ACCEPTED", RecipientType.CANDIDATE, "501").isEmpty());
        assertTrue(notificationRepository.findByIdempotencyKey(TENANT_A, OFFER_SERVICE, eventId,
                "OFFER_REVIEW_LINK", RecipientType.USER, "501").isEmpty());
        assertTrue(notificationRepository.findByIdempotencyKey(TENANT_A, OFFER_SERVICE, eventId,
                "OFFER_REVIEW_LINK", RecipientType.CANDIDATE, "502").isEmpty());
    }

    @Test
    void sameIdentityTwice_isRejectedByTheDatabase() {
        UUID eventId = UUID.randomUUID();
        notificationRepository.saveAndFlush(notification(TENANT_A, eventId, RecipientType.CANDIDATE, "501"));

        assertThrows(DataIntegrityViolationException.class, () -> notificationRepository.saveAndFlush(
                notification(TENANT_A, eventId, RecipientType.CANDIDATE, "501")));
    }

    @Test
    void sameIdentityWithADifferentFingerprint_isStillRejectedByTheDatabase() {
        UUID eventId = UUID.randomUUID();
        notificationRepository.saveAndFlush(notification(TENANT_A, eventId, RecipientType.CANDIDATE, "501"));

        assertThrows(DataIntegrityViolationException.class, () -> notificationRepository.saveAndFlush(new Notification(
                TENANT_A, OFFER_SERVICE, eventId, "OFFER_REVIEW_LINK", 3,
                RecipientType.CANDIDATE, "501", "other@example.com", "Someone Else",
                "{\"changed\": true}", null, "corr-other", OCCURRED_AT.plusHours(1), "b".repeat(64))));
    }

    @Test
    void sameEventFanningOutToOtherRecipientsOrTypes_isAllowed() {
        UUID eventId = UUID.randomUUID();
        notificationRepository.saveAndFlush(notification(TENANT_A, eventId, RecipientType.CANDIDATE, "501"));
        notificationRepository.saveAndFlush(notification(TENANT_A, eventId, RecipientType.USER, "501"));
        notificationRepository.saveAndFlush(notification(TENANT_A, eventId, RecipientType.CANDIDATE, "502"));
        notificationRepository.saveAndFlush(notification(TENANT_B, eventId, RecipientType.CANDIDATE, "501"));

        assertEquals(4, jdbcTemplate.queryForObject(
                "select count(*) from notifications where source_event_id = ?", Integer.class, eventId));
    }

    // ============================================== database CHECK / NOT NULL

    @Test
    void validRawRow_isAccepted() {
        assertEquals(1, insertRow("tenant_id", TENANT_A));
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenant_id", "source_service", "source_event_id", "notification_type",
            "recipient_type", "recipient_id", "recipient_email", "variables", "status", "occurred_at",
            "request_fingerprint", "created_at", "updated_at", "next_attempt_at"})
    void nullRequiredColumn_isRejectedByDatabase(String column) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(column, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenant_id", "source_service", "notification_type", "recipient_id",
            "recipient_email", "recipient_name", "request_fingerprint"})
    void blankText_isRejectedByDatabase(String column) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(column, "   "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "candidate", "SYSTEM", ""})
    void invalidRecipientType_isRejectedByDatabase(String type) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow("recipient_type", type));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RETRYING", "CANCELLED", "DELIVERED", "queued", ""})
    void unknownStatus_isRejectedByDatabase(String status) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow("status", status));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -100})
    void nonPositiveTemplateVersion_isRejectedByDatabase(int version) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow("template_version", version));
    }

    @Test
    void nullOptionalColumns_areAccepted() {
        Map<String, Object> nulls = new LinkedHashMap<>();
        nulls.put("template_version", null);
        nulls.put("recipient_name", null);
        nulls.put("secure_links", null);
        nulls.put("correlation_id", null);

        assertEquals(1, insertRow(nulls));
    }

    @Test
    void nullRequiredField_isRejectedThroughJpaToo() {
        assertThrows(DataIntegrityViolationException.class, () -> notificationRepository.saveAndFlush(new Notification(
                null, OFFER_SERVICE, UUID.randomUUID(), "OFFER_REVIEW_LINK", null,
                RecipientType.CANDIDATE, "501", "candidate@example.com", null,
                "{}", null, null, OCCURRED_AT, FINGERPRINT)));
    }

    // ================================================================ helpers

    private Notification notification(String tenantId, UUID eventId, RecipientType recipientType, String recipientId) {
        return new Notification(tenantId, OFFER_SERVICE, eventId, "OFFER_REVIEW_LINK", 1,
                recipientType, recipientId, "candidate@example.com", "Test Candidate",
                VARIABLES, SECURE_LINKS, "corr-123", OCCURRED_AT, FINGERPRINT);
    }

    private int insertRow(String column, Object value) {
        Map<String, Object> overrides = new LinkedHashMap<>();
        overrides.put(column, value);
        return insertRow(overrides);
    }

    /** A complete raw row with the given columns overridden; JSON columns are cast to jsonb. */
    private int insertRow(Map<String, Object> overrides) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("tenant_id", TENANT_A);
        row.put("source_service", OFFER_SERVICE);
        row.put("source_event_id", UUID.randomUUID());
        row.put("notification_type", "OFFER_REVIEW_LINK");
        row.put("template_version", 1);
        row.put("recipient_type", "CANDIDATE");
        row.put("recipient_id", "501");
        row.put("recipient_email", "candidate@example.com");
        row.put("recipient_name", "Test Candidate");
        row.put("variables", VARIABLES);
        row.put("secure_links", SECURE_LINKS);
        row.put("status", "QUEUED");
        row.put("correlation_id", "corr-123");
        row.put("occurred_at", OCCURRED_AT);
        row.put("request_fingerprint", FINGERPRINT);
        row.put("created_at", OffsetDateTime.now());
        row.put("updated_at", OffsetDateTime.now());
        row.putAll(overrides);

        String columns = String.join(", ", row.keySet());
        String placeholders = row.keySet().stream()
                .map(c -> c.equals("variables") || c.equals("secure_links") ? "?::jsonb" : "?")
                .collect(Collectors.joining(", "));
        return jdbcTemplate.update("insert into notifications (" + columns + ") values (" + placeholders + ")",
                row.values().toArray());
    }

    private String rawColumn(String column, UUID id) {
        return jdbcTemplate.queryForObject("select " + column + "::text from notifications where id = ?",
                String.class, id);
    }
}
