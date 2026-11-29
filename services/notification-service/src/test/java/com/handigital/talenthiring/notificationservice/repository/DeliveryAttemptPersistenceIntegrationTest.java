package com.handigital.talenthiring.notificationservice.repository;

import com.handigital.talenthiring.notificationservice.entity.DeliveryAttempt;
import com.handigital.talenthiring.notificationservice.entity.DeliveryAttemptStatus;
import com.handigital.talenthiring.notificationservice.entity.NotificationStatus;
import com.handigital.talenthiring.notificationservice.provider.ProviderResult;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.Attribute;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * V2: the delivery_attempts table, its constraints and the repository, against
 * Testcontainers PostgreSQL 17 (TestDatabaseIsolation). Each test rolls back.
 */
@SpringBootTest
@Transactional
class DeliveryAttemptPersistenceIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    @Autowired
    private DeliveryAttemptRepository attemptRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ================================================================ schema

    @Test
    void columnTypesAndNullability_matchTheDesign() {
        Map<String, String> types = jdbcTemplate.queryForList("""
                        select column_name, data_type from information_schema.columns
                        where table_name = 'delivery_attempts'""").stream()
                .collect(Collectors.toMap(r -> (String) r.get("column_name"), r -> (String) r.get("data_type")));
        Set<String> nullable = Set.copyOf(jdbcTemplate.queryForList("""
                select column_name from information_schema.columns
                where table_name = 'delivery_attempts' and is_nullable = 'YES'""", String.class));

        assertEquals(13, types.size(), types.toString());
        assertEquals("uuid", types.get("id"));
        assertEquals("uuid", types.get("notification_id"));
        assertEquals("integer", types.get("attempt_number"));
        assertEquals("timestamp with time zone", types.get("started_at"));
        assertEquals("timestamp with time zone", types.get("completed_at"));
        assertEquals(Set.of("provider_message_id", "error_code", "error_message", "completed_at"), nullable);
        assertEquals(255, maxLength("provider_message_id"));
        assertEquals(500, maxLength("error_message"));
        assertEquals(50, maxLength("error_code"));
        assertEquals(50, maxLength("provider"));
    }

    @Test
    void constraintsAndIndexes_matchTheDesign() {
        Set<String> checks = Set.copyOf(jdbcTemplate.queryForList("""
                select conname from pg_constraint
                where conrelid = 'delivery_attempts'::regclass and contype = 'c'""", String.class));
        Set<String> indexes = Set.copyOf(jdbcTemplate.queryForList(
                "select indexname from pg_indexes where tablename = 'delivery_attempts'", String.class));

        assertEquals(Set.of(
                "ck_delivery_attempts_tenant_not_blank",
                "ck_delivery_attempts_attempt_number_positive",
                "ck_delivery_attempts_provider_not_blank",
                "ck_delivery_attempts_status",
                "ck_delivery_attempts_completed_at",
                "ck_delivery_attempts_completed_after_started",
                "ck_delivery_attempts_error_fields",
                "ck_delivery_attempts_provider_message_id"), checks);
        assertEquals(Set.of("delivery_attempts_pkey", "uq_delivery_attempts_notification_attempt",
                "uq_delivery_attempts_one_started", "ix_delivery_attempts_status_started_at",
                "ix_delivery_attempts_tenant_notification"), indexes);
    }

    @Test
    void noForeignKeysAnywhere() {
        assertEquals(0, jdbcTemplate.queryForObject(
                "select count(*) from pg_constraint where contype = 'f'", Integer.class));
    }

    @Test
    void entityHasNoRelationships_andEnumsMatchTheConstraints() {
        assertTrue(entityManager.getMetamodel().entity(DeliveryAttempt.class).getAttributes().stream()
                .noneMatch(Attribute::isAssociation));
        assertEquals(List.of("STARTED", "SUCCEEDED", "RETRYABLE_FAILURE", "PERMANENT_FAILURE"),
                Arrays.stream(DeliveryAttemptStatus.values()).map(Enum::name).toList());
    }

    @ParameterizedTest
    @EnumSource(NotificationStatus.class)
    void everyNotificationStatus_isAcceptedByTheWidenedConstraint(NotificationStatus status) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                insert into notifications (id, tenant_id, source_service, source_event_id, notification_type,
                    recipient_type, recipient_id, recipient_email, variables, status, occurred_at, request_fingerprint)
                values (?, 'tenant-a', 'offer-service', ?, 'INTAKE_TEST', 'CANDIDATE', '501', 'a@example.com',
                    '{}'::jsonb, ?, now(), ?)""", id, UUID.randomUUID(), status.name(), "a".repeat(64));

        assertEquals(status.name(), jdbcTemplate.queryForObject(
                "select status from notifications where id = ?", String.class, id));
    }

    @Test
    void providerResultOutcomes_mapOneToOneOntoAttemptStatuses() {
        assertEquals(DeliveryAttemptStatus.SUCCEEDED, DeliveryAttemptStatus.of(ProviderResult.Outcome.SUCCESS));
        assertEquals(DeliveryAttemptStatus.RETRYABLE_FAILURE,
                DeliveryAttemptStatus.of(ProviderResult.Outcome.RETRYABLE_FAILURE));
        assertEquals(DeliveryAttemptStatus.PERMANENT_FAILURE,
                DeliveryAttemptStatus.of(ProviderResult.Outcome.PERMANENT_FAILURE));
    }

    // ============================================================ round trip

    @Test
    void startedThenCompleted_roundTrips() {
        UUID notificationId = UUID.randomUUID();
        DeliveryAttempt started = attemptRepository.saveAndFlush(
                DeliveryAttempt.started(TENANT_A, notificationId, 1, "logging", OffsetDateTime.now()));
        assertTrue(attemptRepository.existsByTenantIdAndNotificationIdAndStatus(
                TENANT_A, notificationId, DeliveryAttemptStatus.STARTED));

        started.complete(DeliveryAttemptStatus.SUCCEEDED, "logging-123", null, null, OffsetDateTime.now());
        attemptRepository.saveAndFlush(started);
        entityManager.clear();

        DeliveryAttempt found = attemptRepository.findByTenantIdAndId(TENANT_A, started.getId()).orElseThrow();
        assertEquals(notificationId, found.getNotificationId());
        assertEquals(1, found.getAttemptNumber());
        assertEquals("logging", found.getProvider());
        assertEquals(DeliveryAttemptStatus.SUCCEEDED, found.getStatus());
        assertEquals("logging-123", found.getProviderMessageId());
        assertNull(found.getErrorCode());
        assertNull(found.getErrorMessage());
        assertNotNull(found.getStartedAt());
        assertNotNull(found.getCompletedAt());
        assertFalse(found.getCompletedAt().isBefore(found.getStartedAt()));
        assertFalse(attemptRepository.existsByTenantIdAndNotificationIdAndStatus(
                TENANT_A, notificationId, DeliveryAttemptStatus.STARTED));
    }

    @Test
    void anAttemptCompletesExactlyOnce() {
        DeliveryAttempt attempt = DeliveryAttempt.started(TENANT_A, UUID.randomUUID(), 1, "logging", OffsetDateTime.now());
        attempt.complete(DeliveryAttemptStatus.PERMANENT_FAILURE, null, "PROVIDER_PERMANENT", "Rejected", OffsetDateTime.now());

        assertThrows(IllegalStateException.class, () -> attempt.complete(
                DeliveryAttemptStatus.SUCCEEDED, "x", null, null, OffsetDateTime.now()));
        assertThrows(IllegalArgumentException.class, () -> DeliveryAttempt.started(
                        TENANT_A, UUID.randomUUID(), 1, "logging", OffsetDateTime.now())
                .complete(DeliveryAttemptStatus.STARTED, null, null, null, OffsetDateTime.now()));
    }

    @Test
    void overlongErrorAndMessageId_areTruncatedToTheColumnLimits() {
        DeliveryAttempt failed = DeliveryAttempt.started(TENANT_A, UUID.randomUUID(), 1, "logging", OffsetDateTime.now());
        failed.complete(DeliveryAttemptStatus.RETRYABLE_FAILURE, "ignored", "PROVIDER_RETRYABLE", "e".repeat(900),
                OffsetDateTime.now());
        attemptRepository.saveAndFlush(failed);

        assertEquals(500, failed.getErrorMessage().length());
        assertNull(failed.getProviderMessageId(), "a failed attempt never keeps a provider message id");
    }

    @Test
    void latestAttemptNumber_andListing_areTenantScoped() {
        UUID notificationId = UUID.randomUUID();
        assertEquals(0, attemptRepository.findLatestAttemptNumber(TENANT_A, notificationId));
        for (int n = 1; n <= 3; n++) {
            DeliveryAttempt attempt = DeliveryAttempt.started(TENANT_A, notificationId, n, "logging", OffsetDateTime.now());
            attempt.complete(DeliveryAttemptStatus.RETRYABLE_FAILURE, null, "PROVIDER_RETRYABLE", "Busy",
                    OffsetDateTime.now());
            attemptRepository.saveAndFlush(attempt);
        }

        assertEquals(3, attemptRepository.findLatestAttemptNumber(TENANT_A, notificationId));
        assertEquals(0, attemptRepository.findLatestAttemptNumber(TENANT_B, notificationId));
        assertEquals(List.of(1, 2, 3), attemptRepository
                .findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(TENANT_A, notificationId).stream()
                .map(DeliveryAttempt::getAttemptNumber).toList());
        assertTrue(attemptRepository.findByTenantIdAndNotificationIdOrderByAttemptNumberAsc(TENANT_B, notificationId)
                .isEmpty());
    }

    // ===================================================== database guarantees

    @Test
    void duplicateAttemptNumber_isRejected() {
        UUID notificationId = UUID.randomUUID();
        insertRow(Map.of("notification_id", notificationId, "attempt_number", 1));

        assertThrows(DataIntegrityViolationException.class,
                () -> insertRow(Map.of("notification_id", notificationId, "attempt_number", 1)));
    }

    @Test
    void secondStartedAttemptForTheSameNotification_isRejected() {
        UUID notificationId = UUID.randomUUID();
        insertRow(Map.of("notification_id", notificationId, "attempt_number", 1, "status", "STARTED",
                "completed_at", NULL));

        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of(
                "notification_id", notificationId, "attempt_number", 2, "status", "STARTED", "completed_at", NULL)));
    }

    @Test
    void validRawRow_isAccepted() {
        assertEquals(1, insertRow(Map.of()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void nonPositiveAttemptNumber_isRejected(int number) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of("attempt_number", number)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"provider", "tenant_id"})
    void blankProviderOrTenant_isRejected(String column) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of(column, "  ")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"QUEUED", "SENT", "succeeded", ""})
    void unknownAttemptStatus_isRejected(String status) {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of("status", status)));
    }

    @Test
    void completionTimeRules_areEnforced() {
        assertThrows(DataIntegrityViolationException.class,
                () -> insertRow(Map.of("status", "SUCCEEDED", "completed_at", NULL)));
    }

    @Test
    void startedWithACompletionTime_isRejected() {
        assertThrows(DataIntegrityViolationException.class,
                () -> insertRow(Map.of("status", "STARTED", "completed_at", OffsetDateTime.now())));
    }

    @Test
    void completedBeforeStarted_isRejected() {
        OffsetDateTime started = OffsetDateTime.now();
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of(
                "started_at", started, "completed_at", started.minusSeconds(1))));
    }

    @Test
    void failureWithoutAnErrorCode_isRejected() {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of(
                "status", "PERMANENT_FAILURE", "error_code", NULL)));
    }

    @Test
    void successWithAnError_isRejected() {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of(
                "status", "SUCCEEDED", "error_code", "X")));
    }

    @Test
    void failureWithAProviderMessageId_isRejected() {
        assertThrows(DataIntegrityViolationException.class, () -> insertRow(Map.of(
                "status", "RETRYABLE_FAILURE", "error_code", "PROVIDER_RETRYABLE", "provider_message_id", "m-1")));
    }

    // ================================================================ helpers

    /** Marker for "this column is NULL" — Map.of cannot hold nulls. */
    private static final Object NULL = new Object();

    /** A complete SUCCEEDED row with the given columns overridden. */
    private int insertRow(Map<String, Object> overrides) {
        OffsetDateTime now = OffsetDateTime.now();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.randomUUID());
        row.put("tenant_id", TENANT_A);
        row.put("notification_id", UUID.randomUUID());
        row.put("attempt_number", 1);
        row.put("provider", "logging");
        row.put("status", "SUCCEEDED");
        row.put("provider_message_id", null);
        row.put("error_code", null);
        row.put("error_message", null);
        row.put("started_at", now);
        row.put("completed_at", now);
        row.put("created_at", now);
        row.put("updated_at", now);
        overrides.forEach((column, value) -> row.put(column, value == NULL ? null : value));

        String columns = String.join(", ", row.keySet());
        String placeholders = row.keySet().stream().map(c -> "?").collect(Collectors.joining(", "));
        return jdbcTemplate.update("insert into delivery_attempts (" + columns + ") values (" + placeholders + ")",
                row.values().toArray());
    }

    private int maxLength(String column) {
        return jdbcTemplate.queryForObject("""
                select character_maximum_length from information_schema.columns
                where table_name = 'delivery_attempts' and column_name = ?""", Integer.class, column);
    }
}
