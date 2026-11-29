package com.handigital.talenthiring.offerservice.repository;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Migration & trigger integration test for V12 rate_card_versions lifecycle immutability.
 * Comprehensive coverage for DEF-32 (legacy activation), DEF-33 (acceptance protection),
 * DEF-34 (lifecycle transitions & field-level immutability across all 10 transitions),
 * DEF-35 (accepted evidence CHECK isolation & SQL NULL semantics),
 * DEF-36 (direct DRAFT/SENT insert lifecycle evidence validation), and
 * DEF-37 (outbox cardVersion preflight, NULL handling & deterministic numeric validation).
 */
@SpringBootTest
class RateCardVersionTriggerTest {

    private static final String SCHEMA = "v12_trigger_test";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    @AfterEach
    void dropScratchSchema() {
        jdbcTemplate.execute("drop schema if exists " + SCHEMA + " cascade");
    }

    private Flyway flyway(String target) {
        var configuration = Flyway.configure()
                .dataSource(dataSource)
                .schemas(SCHEMA)
                .createSchemas(true)
                .locations("classpath:db/migration");
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    private record SeededLegacyCard(UUID offerId, UUID rateCardId, UUID versionId) {}

    /**
     * Seeds an offer and legacy SENT rate card at V11, then migrates to V12.
     * The card is backfilled into rate_card_versions with NULL token and NULL digest.
     */
    private SeededLegacyCard seedLegacySentCardAndMigrateToV12() {
        flyway("11").migrate();

        UUID offerId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        int candidateId = 1001;

        jdbcTemplate.update("insert into " + SCHEMA + ".offers (id, tenant_id, application_id, candidate_id, job_id,"
                        + " creator_user_id, candidate_name, job_title, employment_type, salary, currency, status)"
                        + " values (?, 'tenant-a', ?, ?, ?, 1, 'Candidate A', 'Senior Developer', 'FULL_TIME', 100000, 'INR', 'ACCEPTED')",
                offerId, applicationId, candidateId, jobId);

        UUID rateCardId = UUID.randomUUID();
        jdbcTemplate.update("insert into " + SCHEMA + ".rate_cards ("
                        + " id, tenant_id, offer_id, application_id, candidate_id, job_id, role, project,"
                        + " employment_type, billing_type, currency, rate, start_date, end_date, max_hours, notes,"
                        + " status, version, created_by_user_id, sent_at"
                        + " ) values (?, 'tenant-a', ?, ?, ?, ?, 'Backend Engineer', 'Core Platform',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-03-01', '2026-09-01', 40, 'Initial legacy notes',"
                        + " 'SENT', 1, 1, CURRENT_TIMESTAMP)",
                rateCardId, offerId, applicationId, candidateId, jobId);

        flyway("12").migrate();

        UUID versionId = jdbcTemplate.queryForObject(
                "select id from " + SCHEMA + ".rate_card_versions where rate_card_id = ?",
                UUID.class, rateCardId);

        return new SeededLegacyCard(offerId, rateCardId, versionId);
    }

    /**
     * Seeds an offer and legacy DRAFT rate card at V11, then migrates to V12.
     */
    private SeededLegacyCard seedDraftCardAndMigrateToV12() {
        flyway("11").migrate();

        UUID offerId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        int candidateId = 1002;

        jdbcTemplate.update("insert into " + SCHEMA + ".offers (id, tenant_id, application_id, candidate_id, job_id,"
                        + " creator_user_id, candidate_name, job_title, employment_type, salary, currency, status)"
                        + " values (?, 'tenant-a', ?, ?, ?, 1, 'Candidate B', 'Junior Developer', 'FULL_TIME', 80000, 'INR', 'ACCEPTED')",
                offerId, applicationId, candidateId, jobId);

        UUID rateCardId = UUID.randomUUID();
        jdbcTemplate.update("insert into " + SCHEMA + ".rate_cards ("
                        + " id, tenant_id, offer_id, application_id, candidate_id, job_id, role, project,"
                        + " employment_type, billing_type, currency, rate, start_date, end_date, max_hours, notes,"
                        + " status, version, created_by_user_id, sent_at"
                        + " ) values (?, 'tenant-a', ?, ?, ?, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 70.00, '2026-04-01', '2026-10-01', 35, 'Draft notes',"
                        + " 'DRAFT', 1, 1, NULL)",
                rateCardId, offerId, applicationId, candidateId, jobId);

        flyway("12").migrate();

        UUID versionId = jdbcTemplate.queryForObject(
                "select id from " + SCHEMA + ".rate_card_versions where rate_card_id = ?",
                UUID.class, rateCardId);

        return new SeededLegacyCard(offerId, rateCardId, versionId);
    }

    /**
     * Helper that seeds a legacy card and activates it into standard active SENT status.
     */
    private SeededLegacyCard seedAndActivateCard() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();
        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " public_token_jti = 'valid-token-jti',"
                        + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                        + " where id = ?",
                seeded.versionId());
        return seeded;
    }

    private String computeExpectedTermsDigest(UUID rateCardId) {
        return jdbcTemplate.queryForObject(
                "select encode(digest(convert_to(" + SCHEMA + ".rcv_canonical_commercial_terms_json("
                        + " application_id, billing_type, currency, employment_type, end_date, max_hours, notes,"
                        + " rate, rate_card_id, role, start_date, version_number), 'UTF8'), 'sha256'), 'hex')"
                        + " from " + SCHEMA + ".rate_card_versions where rate_card_id = ?",
                String.class, rateCardId);
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    // ========================================================================
    // SECTION 1: DEF-32 Tests — Legacy SENT Activation (SENT -> SENT Case A)
    // ========================================================================

    @Test
    void test1_validLegacyActivationSucceeds() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " public_token_jti = 'token-jti-123',"
                        + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                        + " where id = ?",
                seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        String tokenJti = jdbcTemplate.queryForObject(
                "select public_token_jti from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());

        assertEquals("SENT", status);
        assertEquals("token-jti-123", tokenJti);
    }

    @Test
    void test2_legacyActivationComputesDigestFromOldTerms() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();

        String expectedDigest = computeExpectedTermsDigest(seeded.rateCardId());
        assertNotNull(expectedDigest);

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " public_token_jti = 'token-jti-computed',"
                        + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                        + " where id = ?",
                seeded.versionId());

        String actualDigest = jdbcTemplate.queryForObject(
                "select commercial_terms_digest from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());

        assertEquals(expectedDigest, actualDigest);
    }

    @Test
    void test3_legacyActivationWithChangedNotesFails() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " notes = 'Tampered notes during activation',"
                                + " public_token_jti = 'token-jti-tampered',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SENT_IMMUTABLE")
                || ex.getMessage().contains("RCV_ERR_LEGACY_ACTIVATE_TERMS_MUTATION"), ex.getMessage());
    }

    @Test
    void test4_legacyActivationWithChangedBillingTypeFails() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " billing_type = 'MONTHLY',"
                                + " public_token_jti = 'token-jti-billing-tamper',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SENT_IMMUTABLE")
                || ex.getMessage().contains("RCV_ERR_LEGACY_ACTIVATE_TERMS_MUTATION"), ex.getMessage());
    }

    @Test
    void test5_legacyActivationWithArbitraryDigestFails() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " commercial_terms_digest = '0000000000000000000000000000000000000000000000000000000000000000',"
                                + " public_token_jti = 'token-jti-fake-digest',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_LEGACY_DIGEST_MISMATCH"), ex.getMessage());
    }

    @Test
    void test5b_legacyActivationWithChangedRateAndInjectedDigestFails() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();

        String tamperedDigest = jdbcTemplate.queryForObject(
                "select encode(digest(convert_to(" + SCHEMA + ".rcv_canonical_commercial_terms_json("
                        + " application_id, billing_type, currency, employment_type, end_date, max_hours, notes,"
                        + " 150.00, rate_card_id, role, start_date, version_number), 'UTF8'), 'sha256'), 'hex')"
                        + " from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " rate = 150.00,"
                                + " commercial_terms_digest = ?,"
                                + " public_token_jti = 'token-jti-rate-tamper',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                                + " where id = ?",
                        tamperedDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_LEGACY_ACTIVATE_TERMS_MUTATION")
                || ex.getMessage().contains("RCV_ERR_SENT_IMMUTABLE")
                || ex.getMessage().contains("RCV_ERR_LEGACY_DIGEST_MISMATCH"), ex.getMessage());
    }

    // ========================================================================
    // SECTION 2: DEF-33 Tests — SENT -> ACCEPTED Commercial Terms & Timestamp
    // ========================================================================

    @Test
    void test6_sentToAcceptedWithChangedCurrencyFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " currency = 'USD',"
                                + " candidate_signature_name = 'Candidate Signature',"
                                + " candidate_ip = '192.168.1.100',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_ACCEPT_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test7_sentToAcceptedWithChangedEmploymentTypeFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " employment_type = 'CONTRACT',"
                                + " candidate_signature_name = 'Candidate Signature',"
                                + " candidate_ip = '192.168.1.100',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_ACCEPT_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test8_sentToAcceptedWithChangedNotesFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " notes = 'Candidate modified notes unilaterally',"
                                + " candidate_signature_name = 'Candidate Signature',"
                                + " candidate_ip = '192.168.1.100',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_ACCEPT_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test9_legitimateSentToAcceptedSucceeds() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'ACCEPTED',"
                        + " candidate_signature_name = 'John Doe',"
                        + " candidate_ip = '203.0.113.195',"
                        + " candidate_user_agent = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)',"
                        + " consent_statement_version = 'v1.0',"
                        + " consent_statement_text = ?,"
                        + " consent_statement_digest = ?"
                        + " where id = ?",
                consentText, consentDigest, seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        String sig = jdbcTemplate.queryForObject(
                "select candidate_signature_name from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());

        assertEquals("ACCEPTED", status);
        assertEquals("John Doe", sig);
    }

    @Test
    void test10_sentToAcceptedWithNullAcceptedAtAssignsCurrentTimestamp() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        Instant beforeAcceptance = Instant.now().minusSeconds(5);

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'ACCEPTED',"
                        + " accepted_at = NULL,"
                        + " candidate_signature_name = 'Jane Doe',"
                        + " candidate_ip = '198.51.100.10',"
                        + " candidate_user_agent = 'Mozilla/5.0',"
                        + " consent_statement_version = 'v1.0',"
                        + " consent_statement_text = ?,"
                        + " consent_statement_digest = ?"
                        + " where id = ?",
                consentText, consentDigest, seeded.versionId());

        assertEquals(1, updated);

        Timestamp actualAcceptedAt = jdbcTemplate.queryForObject(
                "select accepted_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualAcceptedAt);
        assertTrue(actualAcceptedAt.toInstant().isAfter(beforeAcceptance));
        assertTrue(actualAcceptedAt.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test11_sentToAcceptedWithHistoricalAcceptedAtOverwritesWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        Instant beforeAcceptance = Instant.now().minusSeconds(5);
        Timestamp historicalTimestamp = Timestamp.valueOf("2020-01-01 10:00:00");

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'ACCEPTED',"
                        + " accepted_at = ?,"
                        + " candidate_signature_name = 'Jane Doe',"
                        + " candidate_ip = '198.51.100.10',"
                        + " candidate_user_agent = 'Mozilla/5.0',"
                        + " consent_statement_version = 'v1.0',"
                        + " consent_statement_text = ?,"
                        + " consent_statement_digest = ?"
                        + " where id = ?",
                historicalTimestamp, consentText, consentDigest, seeded.versionId());

        assertEquals(1, updated);

        Timestamp actualAcceptedAt = jdbcTemplate.queryForObject(
                "select accepted_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualAcceptedAt);
        assertNotEquals(historicalTimestamp.toInstant(), actualAcceptedAt.toInstant());
        assertTrue(actualAcceptedAt.toInstant().isAfter(beforeAcceptance));
        assertTrue(actualAcceptedAt.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test12_sentToAcceptedWithFutureAcceptedAtOverwritesWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        Instant beforeAcceptance = Instant.now().minusSeconds(5);
        Timestamp futureTimestamp = Timestamp.valueOf("2099-12-31 23:59:59");

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'ACCEPTED',"
                        + " accepted_at = ?,"
                        + " candidate_signature_name = 'Jane Doe',"
                        + " candidate_ip = '198.51.100.10',"
                        + " candidate_user_agent = 'Mozilla/5.0',"
                        + " consent_statement_version = 'v1.0',"
                        + " consent_statement_text = ?,"
                        + " consent_statement_digest = ?"
                        + " where id = ?",
                futureTimestamp, consentText, consentDigest, seeded.versionId());

        assertEquals(1, updated);

        Timestamp actualAcceptedAt = jdbcTemplate.queryForObject(
                "select accepted_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualAcceptedAt);
        assertNotEquals(futureTimestamp.toInstant(), actualAcceptedAt.toInstant());
        assertTrue(actualAcceptedAt.toInstant().isAfter(beforeAcceptance));
        assertTrue(actualAcceptedAt.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    // ========================================================================
    // SECTION 3: Timestamp Ownership Tests — Database Unconditional Generation
    // ========================================================================

    @Test
    void test_sentAt_draftToSent_callerTimestampOverwrittenWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        Instant before = Instant.now().minusSeconds(5);
        Timestamp historicalSentAt = Timestamp.valueOf("2020-01-01 12:00:00");

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'SENT',"
                        + " sent_at = ?,"
                        + " public_token_jti = 'dispatch-jti-ts-test',"
                        + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                        + " where id = ?",
                historicalSentAt, seeded.versionId());
        assertEquals(1, updated);

        Timestamp actualSentAt = jdbcTemplate.queryForObject(
                "select sent_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualSentAt);
        assertNotEquals(historicalSentAt.toInstant(), actualSentAt.toInstant());
        assertTrue(actualSentAt.toInstant().isAfter(before));
        assertTrue(actualSentAt.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test_sentAt_directSentInsert_callerTimestampOverwrittenWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject(
                "select application_id from " + SCHEMA + ".rate_card_versions where id = ?",
                UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject(
                "select job_id from " + SCHEMA + ".rate_card_versions where id = ?",
                UUID.class, seeded.versionId());

        String canonicalJson = jdbcTemplate.queryForObject(
                "select " + SCHEMA + ".rcv_canonical_commercial_terms_json(?, 'HOURLY', 'INR', 'FREELANCER', '2026-10-01'::date, 35, 'Version 2 direct sent', 85.00, ?, 'Frontend Engineer', '2026-04-01'::date, 2)",
                String.class, appId, seeded.rateCardId());
        String digest = sha256Hex(canonicalJson);

        Instant before = Instant.now().minusSeconds(5);
        Timestamp futureSentAt = Timestamp.valueOf("2099-01-01 00:00:00");

        jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, commercial_terms_digest, sent_at, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Version 2 direct sent', ?, ?, 'direct-v2-token', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId, digest, futureSentAt);

        Timestamp actualSentAt = jdbcTemplate.queryForObject(
                "select sent_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, v2Id);

        assertNotNull(actualSentAt);
        assertNotEquals(futureSentAt.toInstant(), actualSentAt.toInstant());
        assertTrue(actualSentAt.toInstant().isAfter(before));
        assertTrue(actualSentAt.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test_revisionRequestedAt_sentToRevisionRequested_callerTimestampOverwrittenWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedAndActivateCard();
        Instant before = Instant.now().minusSeconds(5);
        Timestamp historicalTs = Timestamp.valueOf("2021-06-15 09:30:00");

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_requested_at = ?,"
                        + " revision_notes = 'Candidate requests rate adjustment',"
                        + " revision_requested_by_user_id = 1001,"
                        + " revision_requested_by_name = 'Candidate A'"
                        + " where id = ?",
                historicalTs, seeded.versionId());
        assertEquals(1, updated);

        Timestamp actualTs = jdbcTemplate.queryForObject(
                "select revision_requested_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualTs);
        assertNotEquals(historicalTs.toInstant(), actualTs.toInstant());
        assertTrue(actualTs.toInstant().isAfter(before));
        assertTrue(actualTs.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test_withdrawnAt_draftToWithdrawn_callerTimestampOverwrittenWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        Instant before = Instant.now().minusSeconds(5);
        Timestamp futureTs = Timestamp.valueOf("2099-12-31 23:59:59");

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'WITHDRAWN',"
                        + " withdrawn_at = ?,"
                        + " withdrawn_reason = 'Candidate decided not to proceed',"
                        + " withdrawn_by_user_id = 1,"
                        + " withdrawn_by_name = 'Recruiter Staff'"
                        + " where id = ?",
                futureTs, seeded.versionId());
        assertEquals(1, updated);

        Timestamp actualTs = jdbcTemplate.queryForObject(
                "select withdrawn_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualTs);
        assertNotEquals(futureTs.toInstant(), actualTs.toInstant());
        assertTrue(actualTs.toInstant().isAfter(before));
        assertTrue(actualTs.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test_withdrawnAt_sentToWithdrawn_callerTimestampOverwrittenWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedAndActivateCard();
        Instant before = Instant.now().minusSeconds(5);
        Timestamp historicalTs = Timestamp.valueOf("2019-01-01 00:00:00");

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'WITHDRAWN',"
                        + " withdrawn_at = ?,"
                        + " withdrawn_reason = 'Candidate withdrew after review',"
                        + " withdrawn_by_user_id = 1001,"
                        + " withdrawn_by_name = 'Candidate A'"
                        + " where id = ?",
                historicalTs, seeded.versionId());
        assertEquals(1, updated);

        Timestamp actualTs = jdbcTemplate.queryForObject(
                "select withdrawn_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualTs);
        assertNotEquals(historicalTs.toInstant(), actualTs.toInstant());
        assertTrue(actualTs.toInstant().isAfter(before));
        assertTrue(actualTs.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test_supersededAt_sentToSuperseded_callerTimestampOverwrittenWithCurrentTimestamp() {
        SeededLegacyCard seeded = seedAndActivateCard();

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        Instant before = Instant.now().minusSeconds(5);
        Timestamp futureTs = Timestamp.valueOf("2090-01-01 00:00:00");

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'SUPERSEDED',"
                        + " superseded_at = ?,"
                        + " superseded_by_version_id = ?"
                        + " where id = ?",
                futureTs, v2Id, seeded.versionId());
        assertEquals(1, updated);

        Timestamp actualTs = jdbcTemplate.queryForObject(
                "select superseded_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertNotNull(actualTs);
        assertNotEquals(futureTs.toInstant(), actualTs.toInstant());
        assertTrue(actualTs.toInstant().isAfter(before));
        assertTrue(actualTs.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    // ========================================================================
    // SECTION 4: DEF-35 Tests — Accepted Evidence CHECK Isolation & Non-Blank Consent
    // ========================================================================

    @Test
    void test_ckRcvAcceptedEvidence_isolatedCheckRejectsNullSignatureWhenTriggerDisabled() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        try {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions disable trigger trg_rcv_protect");

            DataAccessException ex = assertThrows(DataAccessException.class, () ->
                    jdbcTemplate.update(
                            "update " + SCHEMA + ".rate_card_versions set"
                                    + " status = 'ACCEPTED',"
                                    + " accepted_at = CURRENT_TIMESTAMP,"
                                    + " candidate_signature_name = NULL,"
                                    + " candidate_ip = '198.51.100.10',"
                                    + " candidate_user_agent = 'Mozilla/5.0',"
                                    + " consent_statement_version = 'v1.0',"
                                    + " consent_statement_text = ?,"
                                    + " consent_statement_digest = ?"
                                    + " where id = ?",
                            consentText, consentDigest, seeded.versionId()));

            assertTrue(ex.getMessage().contains("ck_rcv_accepted_evidence"),
                    "Expected ck_rcv_accepted_evidence violation, got: " + ex.getMessage());
        } finally {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions enable trigger trg_rcv_protect");
        }
    }

    @Test
    void test_ckRcvAcceptedEvidence_isolatedCheckRejectsNullConsentVersionWhenTriggerDisabled() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        try {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions disable trigger trg_rcv_protect");

            DataAccessException ex = assertThrows(DataAccessException.class, () ->
                    jdbcTemplate.update(
                            "update " + SCHEMA + ".rate_card_versions set"
                                    + " status = 'ACCEPTED',"
                                    + " accepted_at = CURRENT_TIMESTAMP,"
                                    + " candidate_signature_name = 'Jane Doe',"
                                    + " candidate_ip = '198.51.100.10',"
                                    + " candidate_user_agent = 'Mozilla/5.0',"
                                    + " consent_statement_version = NULL,"
                                    + " consent_statement_text = ?,"
                                    + " consent_statement_digest = ?"
                                    + " where id = ?",
                            consentText, consentDigest, seeded.versionId()));

            assertTrue(ex.getMessage().contains("ck_rcv_accepted_evidence"),
                    "Expected ck_rcv_accepted_evidence violation, got: " + ex.getMessage());
        } finally {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions enable trigger trg_rcv_protect");
        }
    }

    @Test
    void test_ckRcvAcceptedEvidence_isolatedCheckRejectsBlankConsentVersionWhenTriggerDisabled() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        try {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions disable trigger trg_rcv_protect");

            DataAccessException ex = assertThrows(DataAccessException.class, () ->
                    jdbcTemplate.update(
                            "update " + SCHEMA + ".rate_card_versions set"
                                    + " status = 'ACCEPTED',"
                                    + " accepted_at = CURRENT_TIMESTAMP,"
                                    + " candidate_signature_name = 'Jane Doe',"
                                    + " candidate_ip = '198.51.100.10',"
                                    + " candidate_user_agent = 'Mozilla/5.0',"
                                    + " consent_statement_version = '   ',"
                                    + " consent_statement_text = ?,"
                                    + " consent_statement_digest = ?"
                                    + " where id = ?",
                            consentText, consentDigest, seeded.versionId()));

            assertTrue(ex.getMessage().contains("ck_rcv_accepted_evidence"),
                    "Expected ck_rcv_accepted_evidence violation for blank consent_statement_version, got: " + ex.getMessage());
        } finally {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions enable trigger trg_rcv_protect");
        }
    }

    @Test
    void test_ckRcvAcceptedEvidence_isolatedCheckRejectsInvalidDigestFormatWhenTriggerDisabled() {
        SeededLegacyCard seeded = seedAndActivateCard();

        try {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions disable trigger trg_rcv_protect");

            DataAccessException ex = assertThrows(DataAccessException.class, () ->
                    jdbcTemplate.update(
                            "update " + SCHEMA + ".rate_card_versions set"
                                    + " status = 'ACCEPTED',"
                                    + " accepted_at = CURRENT_TIMESTAMP,"
                                    + " candidate_signature_name = 'Jane Doe',"
                                    + " candidate_ip = '198.51.100.10',"
                                    + " candidate_user_agent = 'Mozilla/5.0',"
                                    + " consent_statement_version = 'v1.0',"
                                    + " consent_statement_text = 'Consent statement',"
                                    + " consent_statement_digest = 'not-a-valid-sha256-digest'"
                                    + " where id = ?",
                            seeded.versionId()));

            assertTrue(ex.getMessage().contains("ck_rcv_accepted_evidence"),
                    "Expected ck_rcv_accepted_evidence violation for bad digest format, got: " + ex.getMessage());
        } finally {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions enable trigger trg_rcv_protect");
        }
    }

    @Test
    void test_ckRcvAcceptedEvidence_isolatedCheckSucceedsWithCompleteValidEvidenceWhenTriggerDisabled() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        try {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions disable trigger trg_rcv_protect");

            int updated = jdbcTemplate.update(
                    "update " + SCHEMA + ".rate_card_versions set"
                            + " status = 'ACCEPTED',"
                            + " accepted_at = CURRENT_TIMESTAMP,"
                            + " candidate_signature_name = 'Jane Doe',"
                            + " candidate_ip = '198.51.100.10',"
                            + " candidate_user_agent = 'Mozilla/5.0',"
                            + " consent_statement_version = 'v1.0',"
                            + " consent_statement_text = ?,"
                            + " consent_statement_digest = ?"
                            + " where id = ?",
                    consentText, consentDigest, seeded.versionId());

            assertEquals(1, updated);
        } finally {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions enable trigger trg_rcv_protect");
        }
    }

    @Test
    void test20_acceptedEvidenceCheckRejectsIndividualNullFields() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        // Case A: Missing candidate_signature_name
        DataAccessException exSig = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_signature_name = NULL,"
                                + " candidate_ip = '198.51.100.10',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));
        assertTrue(exSig.getMessage().contains("ck_rcv_accepted_evidence")
                || exSig.getMessage().contains("RCV_ERR_ACCEPT_NO_SIGNATURE"), exSig.getMessage());

        // Case B: Missing candidate_ip
        DataAccessException exIp = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_signature_name = 'Jane Doe',"
                                + " candidate_ip = NULL,"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));
        assertTrue(exIp.getMessage().contains("ck_rcv_accepted_evidence")
                || exIp.getMessage().contains("RCV_ERR_ACCEPT_NO_TELEMETRY"), exIp.getMessage());

        // Case C: Missing candidate_user_agent
        DataAccessException exUa = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_signature_name = 'Jane Doe',"
                                + " candidate_ip = '198.51.100.10',"
                                + " candidate_user_agent = NULL,"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));
        assertTrue(exUa.getMessage().contains("ck_rcv_accepted_evidence")
                || exUa.getMessage().contains("RCV_ERR_ACCEPT_NO_TELEMETRY"), exUa.getMessage());

        // Case D: Missing consent_statement_version
        DataAccessException exVer = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_signature_name = 'Jane Doe',"
                                + " candidate_ip = '198.51.100.10',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = NULL,"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));
        assertTrue(exVer.getMessage().contains("ck_rcv_accepted_evidence")
                || exVer.getMessage().contains("RCV_ERR_ACCEPT_NO_CONSENT"), exVer.getMessage());

        // Case E: Missing consent_statement_text
        DataAccessException exText = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_signature_name = 'Jane Doe',"
                                + " candidate_ip = '198.51.100.10',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = NULL,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentDigest, seeded.versionId()));
        assertTrue(exText.getMessage().contains("ck_rcv_accepted_evidence")
                || exText.getMessage().contains("RCV_ERR_ACCEPT_NO_CONSENT"), exText.getMessage());

        // Case F: Missing consent_statement_digest
        DataAccessException exDig = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_signature_name = 'Jane Doe',"
                                + " candidate_ip = '198.51.100.10',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = NULL"
                                + " where id = ?",
                        consentText, seeded.versionId()));
        assertTrue(exDig.getMessage().contains("ck_rcv_accepted_evidence")
                || exDig.getMessage().contains("RCV_ERR_CONSENT_DIGEST_MISMATCH"), exDig.getMessage());
    }

    @Test
    void test_acceptedEvidence_blankConsentVersionRejectedUnderTrigger() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_signature_name = 'Jane Doe',"
                                + " candidate_ip = '198.51.100.10',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = '   ',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_ACCEPT_NO_CONSENT")
                || ex.getMessage().contains("ck_rcv_accepted_evidence"), ex.getMessage());
    }

    @Test
    void test21_validLegacyAcceptedRecordUsingMarkerSucceeds() {
        flyway("11").migrate();

        UUID offerId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        int candidateId = 1003;

        jdbcTemplate.update("insert into " + SCHEMA + ".offers (id, tenant_id, application_id, candidate_id, job_id,"
                        + " creator_user_id, candidate_name, job_title, employment_type, salary, currency, status)"
                        + " values (?, 'tenant-a', ?, ?, ?, 1, 'Legacy Candidate', 'Architect', 'FULL_TIME', 150000, 'INR', 'ACCEPTED')",
                offerId, applicationId, candidateId, jobId);

        UUID rateCardId = UUID.randomUUID();
        jdbcTemplate.update("insert into " + SCHEMA + ".rate_cards ("
                        + " id, tenant_id, offer_id, application_id, candidate_id, job_id, role, project,"
                        + " employment_type, billing_type, currency, rate, start_date, end_date, max_hours, notes,"
                        + " status, version, created_by_user_id, sent_at, accepted_at"
                        + " ) values (?, 'tenant-a', ?, ?, ?, ?, 'Principal Architect', 'Cloud Platform',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 120.00, '2026-02-01', '2026-08-01', 40, 'Historical accepted card',"
                        + " 'ACCEPTED', 1, 1, CURRENT_TIMESTAMP - interval '10 days', CURRENT_TIMESTAMP - interval '5 days')",
                rateCardId, offerId, applicationId, candidateId, jobId);

        flyway("12").migrate();

        String consentVer = jdbcTemplate.queryForObject(
                "select consent_statement_version from " + SCHEMA + ".rate_card_versions where rate_card_id = ?",
                String.class, rateCardId);
        Timestamp acceptedAt = jdbcTemplate.queryForObject(
                "select accepted_at from " + SCHEMA + ".rate_card_versions where rate_card_id = ?",
                Timestamp.class, rateCardId);

        assertEquals("LEGACY_UNRECORDED_PRE_V12", consentVer);
        assertNotNull(acceptedAt);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set accepted_at = NULL where rate_card_id = ?",
                        rateCardId));
        assertTrue(ex.getMessage().contains("ck_rcv_accepted_evidence")
                || ex.getMessage().contains("RCV_ERR_TERMINAL_IMMUTABLE"), ex.getMessage());
    }

    @Test
    void test22_validModernAcceptedRecordWithCompleteEvidenceSucceeds() {
        SeededLegacyCard seeded = seedAndActivateCard();

        String consentText = "I accept all terms and conditions.";
        String consentDigest = sha256Hex(consentText);

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'ACCEPTED',"
                        + " candidate_signature_name = 'Alice Smith',"
                        + " candidate_ip = '10.20.30.40',"
                        + " candidate_user_agent = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)',"
                        + " consent_statement_version = 'v2.1',"
                        + " consent_statement_text = ?,"
                        + " consent_statement_digest = ?"
                        + " where id = ?",
                consentText, consentDigest, seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        String version = jdbcTemplate.queryForObject(
                "select consent_statement_version from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());

        assertEquals("ACCEPTED", status);
        assertEquals("v2.1", version);
    }

    // ========================================================================
    // SECTION 5: DEF-34 Tests — Full 10 Lifecycle Transitions Immutability
    // ========================================================================

    // --- Transition 1: DRAFT -> DRAFT ---

    @Test
    void test13_draftToDraftWithUnrelatedEvidenceOrDigestFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        // 1. Legitimate draft update (changing rate & notes) succeeds
        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " rate = 75.00,"
                        + " notes = 'Updated draft notes'"
                        + " where id = ?",
                seeded.versionId());
        assertEquals(1, updated);

        // 2. Setting commercial_terms_digest on DRAFT fails
        DataAccessException exDigest = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " commercial_terms_digest = 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'"
                                + " where id = ?",
                        seeded.versionId()));
        assertTrue(exDigest.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exDigest.getMessage());

        // 3. Setting acceptance evidence on DRAFT fails
        DataAccessException exAccept = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " candidate_signature_name = 'Premature Signature'"
                                + " where id = ?",
                        seeded.versionId()));
        assertTrue(exAccept.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED")
                || exAccept.getMessage().contains("ck_rcv_non_accepted_evidence"), exAccept.getMessage());

        // 4. Setting withdrawal evidence on DRAFT without status change fails
        DataAccessException exWithdraw = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " withdrawn_reason = 'Premature reason'"
                                + " where id = ?",
                        seeded.versionId()));
        assertTrue(exWithdraw.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exWithdraw.getMessage());
    }

    @Test
    void test_draftToDraft_identityAndAuditMutationFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        // Attempt mutating application_id in DRAFT
        DataAccessException exApp = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set application_id = ? where id = ?",
                        UUID.randomUUID(), seeded.versionId()));
        assertTrue(exApp.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE"), exApp.getMessage());

        // Attempt mutating created_by_user_id in DRAFT
        DataAccessException exUser = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set created_by_user_id = 999 where id = ?",
                        seeded.versionId()));
        assertTrue(exUser.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE"), exUser.getMessage());
    }

    // --- Transition 2: DRAFT -> SENT (Dispatch) ---

    @Test
    void test_draftToSent_legitimateDispatchSucceeds() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'SENT',"
                        + " public_token_jti = 'dispatch-token-good',"
                        + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                        + " where id = ?",
                seeded.versionId());
        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        String digest = jdbcTemplate.queryForObject(
                "select commercial_terms_digest from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        Timestamp sentAt = jdbcTemplate.queryForObject(
                "select sent_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertEquals("SENT", status);
        assertNotNull(digest);
        assertNotNull(sentAt);
    }

    @Test
    void test14_draftToSentWithUnrelatedLifecycleEvidenceFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SENT',"
                                + " public_token_jti = 'token-jti-dispatch',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days',"
                                + " candidate_signature_name = 'Premature Signature'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_DISPATCH_INVALID_EVIDENCE")
                || ex.getMessage().contains("ck_rcv_non_accepted_evidence"), ex.getMessage());
    }

    @Test
    void test15_draftToSentWithCommercialTermsMutationFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SENT',"
                                + " rate = 120.00,"
                                + " public_token_jti = 'token-jti-dispatch',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_DISPATCH_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test_draftToSent_identityMutationFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SENT',"
                                + " tenant_id = 'tenant-hacker',"
                                + " public_token_jti = 'token-jti-dispatch',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '7 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE"), ex.getMessage());
    }

    // --- Transition 3: SENT -> SENT (Standard Resend, Case B) ---

    @Test
    void test_sentToSent_legitimateStandardResendSucceeds() {
        SeededLegacyCard seeded = seedAndActivateCard();

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " public_token_jti = 'fresh-resend-jti-456',"
                        + " public_token_expires_at = CURRENT_TIMESTAMP + interval '14 days'"
                        + " where id = ?",
                seeded.versionId());

        assertEquals(1, updated);

        String tokenJti = jdbcTemplate.queryForObject(
                "select public_token_jti from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        assertEquals("fresh-resend-jti-456", tokenJti);
    }

    @Test
    void test_sentToSent_standardResendTermsMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " rate = 99.00,"
                                + " public_token_jti = 'fresh-resend-jti-tamper',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '14 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SENT_IMMUTABLE")
                || ex.getMessage().contains("RCV_ERR_RESEND_TERMS_MUTATION"), ex.getMessage());
    }

    @Test
    void test_sentToSent_standardResendDigestMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " commercial_terms_digest = '1111111111111111111111111111111111111111111111111111111111111111',"
                                + " public_token_jti = 'fresh-resend-jti-tamper',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '14 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_RESEND_DIGEST_MUTATION"), ex.getMessage());
    }

    @Test
    void test_sentToSent_standardResendSameJtiFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " public_token_jti = 'valid-token-jti',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '14 days'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_RESEND_SAME_JTI"), ex.getMessage());
    }

    @Test
    void test_sentToSent_standardResendNonExtendedExpiryFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " public_token_jti = 'fresh-resend-jti-past',"
                                + " public_token_expires_at = CURRENT_TIMESTAMP + interval '1 hour'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_RESEND_EXPIRY_NOT_EXTENDED"), ex.getMessage());
    }

    // --- Transition 4: SENT -> ACCEPTED (Evidence & Tamper) ---

    @Test
    void test_sentToAccepted_dispatchEvidenceMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " public_token_jti = 'tampered-token-jti',"
                                + " candidate_signature_name = 'Candidate Signature',"
                                + " candidate_ip = '192.168.1.100',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_ACCEPT_DISPATCH_MUTATED"), ex.getMessage());
    }

    @Test
    void test_sentToAccepted_unrelatedEvidenceFails() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " revision_notes = 'Unrelated revision note',"
                                + " candidate_signature_name = 'Candidate Signature',"
                                + " candidate_ip = '192.168.1.100',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_ACCEPT_INVALID_EVIDENCE"), ex.getMessage());
    }

    @Test
    void test_sentToAccepted_identityMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'ACCEPTED',"
                                + " candidate_id = 9999,"
                                + " candidate_signature_name = 'Candidate Signature',"
                                + " candidate_ip = '192.168.1.100',"
                                + " candidate_user_agent = 'Mozilla/5.0',"
                                + " consent_statement_version = 'v1.0',"
                                + " consent_statement_text = ?,"
                                + " consent_statement_digest = ?"
                                + " where id = ?",
                        consentText, consentDigest, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE")
                || ex.getMessage().contains("RCV_ERR_ACCEPT_IDENTITY_MUTATED"), ex.getMessage());
    }

    // --- Transition 5: SENT -> REVISION_REQUESTED ---

    @Test
    void test_sentToRevisionRequested_legitimateTransitionSucceeds() {
        SeededLegacyCard seeded = seedAndActivateCard();

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Candidate requested higher hourly rate',"
                        + " revision_requested_by_user_id = 1001,"
                        + " revision_requested_by_name = 'Candidate A'"
                        + " where id = ?",
                seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        String notes = jdbcTemplate.queryForObject(
                "select revision_notes from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        Timestamp revTs = jdbcTemplate.queryForObject(
                "select revision_requested_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertEquals("REVISION_REQUESTED", status);
        assertEquals("Candidate requested higher hourly rate", notes);
        assertNotNull(revTs);
    }

    @Test
    void test16_sentToRevisionRequestedWithCommercialTermsMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'REVISION_REQUESTED',"
                                + " rate = 110.00,"
                                + " revision_notes = 'Requested higher rate'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_REVISION_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test17_sentToRevisionRequestedWithUnrelatedWithdrawalEvidenceFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'REVISION_REQUESTED',"
                                + " revision_notes = 'Valid revision note',"
                                + " withdrawn_reason = 'Unrelated withdrawal note'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_REVISION_INVALID_EVIDENCE"), ex.getMessage());
    }

    @Test
    void test_sentToRevisionRequested_dispatchEvidenceMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'REVISION_REQUESTED',"
                                + " revision_notes = 'Valid revision note',"
                                + " public_token_jti = 'tampered-token-on-revision'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_REVISION_DISPATCH_MUTATED"), ex.getMessage());
    }

    @Test
    void test_sentToRevisionRequested_identityMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'REVISION_REQUESTED',"
                                + " revision_notes = 'Valid revision note',"
                                + " job_id = ?"
                                + " where id = ?",
                        UUID.randomUUID(), seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE"), ex.getMessage());
    }

    // --- Transition 6: DRAFT -> WITHDRAWN ---

    @Test
    void test_draftToWithdrawn_legitimateTransitionSucceeds() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'WITHDRAWN',"
                        + " withdrawn_reason = 'Candidate position closed before dispatch',"
                        + " withdrawn_by_user_id = 1,"
                        + " withdrawn_by_name = 'Recruiter Staff'"
                        + " where id = ?",
                seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        Timestamp withdrawnAt = jdbcTemplate.queryForObject(
                "select withdrawn_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertEquals("WITHDRAWN", status);
        assertNotNull(withdrawnAt);
    }

    @Test
    void test_draftToWithdrawn_commercialTermsMutationFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " rate = 135.00,"
                                + " withdrawn_reason = 'Candidate cancelled'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_WITHDRAW_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test_draftToWithdrawn_identityMutationFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " application_id = ?,"
                                + " withdrawn_reason = 'Candidate cancelled'"
                                + " where id = ?",
                        UUID.randomUUID(), seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE"), ex.getMessage());
    }

    @Test
    void test_draftToWithdrawn_unrelatedEvidenceFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " candidate_signature_name = 'Unrelated Signature',"
                                + " withdrawn_reason = 'Candidate cancelled'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_WITHDRAW_INVALID_EVIDENCE")
                || ex.getMessage().contains("ck_rcv_non_accepted_evidence"), ex.getMessage());
    }

    // --- Transition 7: SENT -> WITHDRAWN ---

    @Test
    void test_sentToWithdrawn_legitimateTransitionSucceeds() {
        SeededLegacyCard seeded = seedAndActivateCard();

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'WITHDRAWN',"
                        + " withdrawn_reason = 'Client project budget cut',"
                        + " withdrawn_by_user_id = 1,"
                        + " withdrawn_by_name = 'Recruiter Lead'"
                        + " where id = ?",
                seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        Timestamp withdrawnAt = jdbcTemplate.queryForObject(
                "select withdrawn_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertEquals("WITHDRAWN", status);
        assertNotNull(withdrawnAt);
    }

    @Test
    void test18_withdrawnTransitionWithCommercialTermsMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " currency = 'USD',"
                                + " withdrawn_reason = 'Candidate found another offer'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_WITHDRAW_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test_sentToWithdrawn_dispatchEvidenceMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " public_token_jti = 'modified-token-on-withdrawal',"
                                + " withdrawn_reason = 'Withdrawn by candidate'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_WITHDRAW_DISPATCH_MUTATED"), ex.getMessage());
    }

    @Test
    void test_sentToWithdrawn_unrelatedEvidenceFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " candidate_signature_name = 'Premature Signature',"
                                + " withdrawn_reason = 'Withdrawn by candidate'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_WITHDRAW_INVALID_EVIDENCE")
                || ex.getMessage().contains("ck_rcv_non_accepted_evidence"), ex.getMessage());
    }

    // --- Transition 8: REVISION_REQUESTED -> WITHDRAWN ---

    @Test
    void test23_legitimateRevisionRequestAndWithdrawalSucceed() {
        SeededLegacyCard seeded = seedAndActivateCard();

        // 1. Legitimate revision request
        int revUpdated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Candidate requested 10% increase',"
                        + " revision_requested_by_user_id = 1001,"
                        + " revision_requested_by_name = 'Candidate A'"
                        + " where id = ?",
                seeded.versionId());
        assertEquals(1, revUpdated);

        // 2. Legitimate withdrawal from REVISION_REQUESTED
        int withdrawUpdated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'WITHDRAWN',"
                        + " withdrawn_reason = 'Counter-offer rejected, candidate withdrew',"
                        + " withdrawn_by_user_id = 1,"
                        + " withdrawn_by_name = 'Recruiter Staff'"
                        + " where id = ?",
                seeded.versionId());
        assertEquals(1, withdrawUpdated);

        String finalStatus = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        assertEquals("WITHDRAWN", finalStatus);
    }

    @Test
    void test_revisionRequestedToWithdrawn_revisionEvidenceMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Original revision note',"
                        + " revision_requested_by_user_id = 1001,"
                        + " revision_requested_by_name = 'Candidate A'"
                        + " where id = ?",
                seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " revision_notes = 'Tampered revision note on withdrawal',"
                                + " withdrawn_reason = 'Candidate rejected counter-offer'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_WITHDRAW_REVISION_MUTATED"), ex.getMessage());
    }

    @Test
    void test_revisionRequestedToWithdrawn_commercialTermsMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Original revision note'"
                        + " where id = ?",
                seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'WITHDRAWN',"
                                + " currency = 'EUR',"
                                + " withdrawn_reason = 'Candidate rejected counter-offer'"
                                + " where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_WITHDRAW_TERMS_MUTATED"), ex.getMessage());
    }

    // --- Transition 9: SENT -> SUPERSEDED ---

    @Test
    void test_sentToSuperseded_legitimateTransitionSucceeds() {
        SeededLegacyCard seeded = seedAndActivateCard();

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'SUPERSEDED',"
                        + " superseded_by_version_id = ?"
                        + " where id = ?",
                v2Id, seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        UUID supersededBy = jdbcTemplate.queryForObject(
                "select superseded_by_version_id from " + SCHEMA + ".rate_card_versions where id = ?",
                UUID.class, seeded.versionId());
        Timestamp supersededAt = jdbcTemplate.queryForObject(
                "select superseded_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, seeded.versionId());

        assertEquals("SUPERSEDED", status);
        assertEquals(v2Id, supersededBy);
        assertNotNull(supersededAt);
    }

    @Test
    void test_sentToSuperseded_selfSupersedeFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SUPERSEDED',"
                                + " superseded_by_version_id = ?"
                                + " where id = ?",
                        seeded.versionId(), seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SUPERSEDED_SELF"), ex.getMessage());
    }

    @Test
    void test_sentToSuperseded_commercialTermsMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SUPERSEDED',"
                                + " rate = 150.00,"
                                + " superseded_by_version_id = ?"
                                + " where id = ?",
                        v2Id, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SUPERSEDED_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test_sentToSuperseded_dispatchEvidenceMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SUPERSEDED',"
                                + " public_token_jti = 'tampered-token-on-supersede',"
                                + " superseded_by_version_id = ?"
                                + " where id = ?",
                        v2Id, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SUPERSEDED_DISPATCH_MUTATED"), ex.getMessage());
    }

    @Test
    void test19_supersededTransitionWithUnrelatedLifecycleEvidenceFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 90.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SUPERSEDED',"
                                + " superseded_by_version_id = ?,"
                                + " candidate_signature_name = 'Unrelated Signature'"
                                + " where id = ?",
                        v2Id, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SUPERSEDED_INVALID_EVIDENCE")
                || ex.getMessage().contains("ck_rcv_non_accepted_evidence"), ex.getMessage());
    }

    // --- Transition 10: REVISION_REQUESTED -> SUPERSEDED ---

    @Test
    void test_revisionRequestedToSuperseded_legitimateTransitionSucceeds() {
        SeededLegacyCard seeded = seedAndActivateCard();

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Candidate wants higher hourly rate',"
                        + " revision_requested_by_user_id = 1001,"
                        + " revision_requested_by_name = 'Candidate A'"
                        + " where id = ?",
                seeded.versionId());

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        int updated = jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'SUPERSEDED',"
                        + " superseded_by_version_id = ?"
                        + " where id = ?",
                v2Id, seeded.versionId());

        assertEquals(1, updated);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, seeded.versionId());
        assertEquals("SUPERSEDED", status);
    }

    @Test
    void test_revisionRequestedToSuperseded_revisionEvidenceMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Original revision notes'"
                        + " where id = ?",
                seeded.versionId());

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SUPERSEDED',"
                                + " revision_notes = 'Tampered revision notes on supersede',"
                                + " superseded_by_version_id = ?"
                                + " where id = ?",
                        v2Id, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SUPERSEDED_REVISION_MUTATED"), ex.getMessage());
    }

    @Test
    void test_revisionRequestedToSuperseded_commercialTermsMutationFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Original revision notes'"
                        + " where id = ?",
                seeded.versionId());

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SUPERSEDED',"
                                + " notes = 'Tampered commercial notes on supersede',"
                                + " superseded_by_version_id = ?"
                                + " where id = ?",
                        v2Id, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SUPERSEDED_TERMS_MUTATED"), ex.getMessage());
    }

    @Test
    void test_revisionRequestedToSuperseded_unrelatedEvidenceFails() {
        SeededLegacyCard seeded = seedAndActivateCard();

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'REVISION_REQUESTED',"
                        + " revision_notes = 'Original revision notes'"
                        + " where id = ?",
                seeded.versionId());

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set"
                                + " status = 'SUPERSEDED',"
                                + " withdrawn_reason = 'Unrelated withdrawn reason',"
                                + " superseded_by_version_id = ?"
                                + " where id = ?",
                        v2Id, seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_SUPERSEDED_INVALID_EVIDENCE"), ex.getMessage());
    }

    // ========================================================================
    // SECTION 6: Terminal Status Immutability & Invalid Transitions
    // ========================================================================

    @Test
    void test_terminalStatus_acceptedRecordCannotBeModified() {
        SeededLegacyCard seeded = seedAndActivateCard();
        String consentText = "I accept the commercial terms as specified.";
        String consentDigest = sha256Hex(consentText);

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'ACCEPTED',"
                        + " candidate_signature_name = 'Candidate Signature',"
                        + " candidate_ip = '192.168.1.100',"
                        + " candidate_user_agent = 'Mozilla/5.0',"
                        + " consent_statement_version = 'v1.0',"
                        + " consent_statement_text = ?,"
                        + " consent_statement_digest = ?"
                        + " where id = ?",
                consentText, consentDigest, seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set notes = 'Attempted update on ACCEPTED' where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_TERMINAL_IMMUTABLE"), ex.getMessage());
    }

    @Test
    void test_terminalStatus_withdrawnRecordCannotBeModified() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'WITHDRAWN',"
                        + " withdrawn_reason = 'Candidate decided not to proceed'"
                        + " where id = ?",
                seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set notes = 'Attempted update on WITHDRAWN' where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_TERMINAL_IMMUTABLE"), ex.getMessage());
    }

    @Test
    void test_terminalStatus_supersededRecordCannotBeModified() {
        SeededLegacyCard seeded = seedAndActivateCard();

        UUID v2Id = UUID.randomUUID();
        jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id,"
                        + " role, employment_type, billing_type, currency, rate, start_date"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1001, ?, 'Backend Engineer', 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-03-01')",
                v2Id, seeded.rateCardId(), UUID.randomUUID(), UUID.randomUUID());

        jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set"
                        + " status = 'SUPERSEDED',"
                        + " superseded_by_version_id = ?"
                        + " where id = ?",
                v2Id, seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set notes = 'Attempted update on SUPERSEDED' where id = ?",
                        seeded.versionId()));

        assertTrue(ex.getMessage().contains("RCV_ERR_TERMINAL_IMMUTABLE"), ex.getMessage());
    }

    @Test
    void test_invalidTransitions_draftToAcceptedOrRevisionOrSupersededFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();

        // DRAFT -> ACCEPTED fails
        DataAccessException exAccept = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set status = 'ACCEPTED' where id = ?",
                        seeded.versionId()));
        assertTrue(exAccept.getMessage().contains("RCV_ERR_INVALID_TRANSITION"), exAccept.getMessage());

        // DRAFT -> REVISION_REQUESTED fails
        DataAccessException exRev = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set status = 'REVISION_REQUESTED' where id = ?",
                        seeded.versionId()));
        assertTrue(exRev.getMessage().contains("RCV_ERR_INVALID_TRANSITION"), exRev.getMessage());

        // DRAFT -> SUPERSEDED fails
        DataAccessException exSuper = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set status = 'SUPERSEDED' where id = ?",
                        seeded.versionId()));
        assertTrue(exSuper.getMessage().contains("RCV_ERR_INVALID_TRANSITION"), exSuper.getMessage());
    }

    // ========================================================================
    // SECTION 6: DEF-36 Tests — Direct DRAFT/SENT Insert Lifecycle Evidence Validation
    // ========================================================================

    @Test
    void test_directDraftInsert_validDraftInsertSucceeds() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject(
                "select application_id from " + SCHEMA + ".rate_card_versions where id = ?",
                UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject(
                "select job_id from " + SCHEMA + ".rate_card_versions where id = ?",
                UUID.class, seeded.versionId());

        jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Version 2 direct draft')",
                v2Id, seeded.rateCardId(), appId, jobId);

        String status = jdbcTemplate.queryForObject(
                "select status from " + SCHEMA + ".rate_card_versions where id = ?",
                String.class, v2Id);
        assertEquals("DRAFT", status);
    }

    @Test
    void test_directDraftInsert_withSentEvidenceFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        // sent_at
        DataAccessException exSentAt = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, sent_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', CURRENT_TIMESTAMP)",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exSentAt.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exSentAt.getMessage());

        // public_token_jti
        DataAccessException exJti = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'token-jti')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exJti.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exJti.getMessage());

        // public_token_expires_at
        DataAccessException exExp = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exExp.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exExp.getMessage());

        // commercial_terms_digest
        DataAccessException exDigest = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, commercial_terms_digest"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6a1b2')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exDigest.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exDigest.getMessage());
    }

    @Test
    void test_directDraftInsert_withSubsequentLifecycleEvidenceFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        // acceptance evidence (candidate_signature_name)
        DataAccessException exSig = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, candidate_signature_name"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'John Doe')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exSig.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED") || exSig.getMessage().contains("ck_rcv_non_accepted_evidence"), exSig.getMessage());

        // revision evidence (revision_notes)
        DataAccessException exRev = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, revision_notes"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'Revision needed')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exRev.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exRev.getMessage());

        // withdrawn evidence (withdrawn_reason)
        DataAccessException exWith = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, withdrawn_reason"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'Candidate withdrew')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exWith.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exWith.getMessage());

        // superseded evidence (superseded_at)
        DataAccessException exSup = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, superseded_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'DRAFT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', CURRENT_TIMESTAMP)",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exSup.getMessage().contains("RCV_ERR_DRAFT_EVIDENCE_PROHIBITED"), exSup.getMessage());
    }

    @Test
    void test_directSentInsert_validSentInsertWithoutDigestComputesDigestAndAssignsSentAt() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        String canonicalJson = jdbcTemplate.queryForObject(
                "select " + SCHEMA + ".rcv_canonical_commercial_terms_json(?, 'HOURLY', 'INR', 'FREELANCER', '2026-10-01'::date, 35, 'Version 2 direct sent without digest', 85.00, ?, 'Frontend Engineer', '2026-04-01'::date, 2)",
                String.class, appId, seeded.rateCardId());
        String expectedDigest = sha256Hex(canonicalJson);

        Instant before = Instant.now().minusSeconds(5);

        // commercial_terms_digest is NULL - database computes it automatically
        jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, commercial_terms_digest, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Version 2 direct sent without digest', NULL, 'direct-sent-token-1', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId);

        String actualDigest = jdbcTemplate.queryForObject("select commercial_terms_digest from " + SCHEMA + ".rate_card_versions where id = ?", String.class, v2Id);
        Timestamp actualSentAt = jdbcTemplate.queryForObject("select sent_at from " + SCHEMA + ".rate_card_versions where id = ?", Timestamp.class, v2Id);

        assertEquals(expectedDigest, actualDigest);
        assertNotNull(actualSentAt);
        assertTrue(actualSentAt.toInstant().isAfter(before));
    }

    @Test
    void test_directSentInsert_validSentInsertWithMatchingDigestSucceeds() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        String canonicalJson = jdbcTemplate.queryForObject(
                "select " + SCHEMA + ".rcv_canonical_commercial_terms_json(?, 'HOURLY', 'INR', 'FREELANCER', '2026-10-01'::date, 35, 'Version 2 direct sent matching digest', 85.00, ?, 'Frontend Engineer', '2026-04-01'::date, 2)",
                String.class, appId, seeded.rateCardId());
        String matchingDigest = sha256Hex(canonicalJson);

        jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, commercial_terms_digest, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Version 2 direct sent matching digest', ?, 'direct-sent-token-2', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId, matchingDigest);

        String actualDigest = jdbcTemplate.queryForObject("select commercial_terms_digest from " + SCHEMA + ".rate_card_versions where id = ?", String.class, v2Id);
        assertEquals(matchingDigest, actualDigest);
    }

    @Test
    void test_directSentInsert_callerProvidedHistoricalSentAtOverwrittenWithDatabaseTimestamp() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        Instant before = Instant.now().minusSeconds(5);
        Timestamp historicalSentAt = Timestamp.valueOf("2020-01-01 00:00:00");

        jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, sent_at, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Version 2 historical sent_at', ?, 'direct-v2-hist-token', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId, historicalSentAt);

        Timestamp actualSentAt = jdbcTemplate.queryForObject(
                "select sent_at from " + SCHEMA + ".rate_card_versions where id = ?",
                Timestamp.class, v2Id);

        assertNotNull(actualSentAt);
        assertNotEquals(historicalSentAt.toInstant(), actualSentAt.toInstant());
        assertTrue(actualSentAt.toInstant().isAfter(before));
        assertTrue(actualSentAt.toInstant().isBefore(Instant.now().plusSeconds(5)));
    }

    @Test
    void test_directSentInsert_missingStartDateFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, NULL, '2026-10-01', 35, 'Notes', 'token-jti', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(ex.getMessage().contains("RCV_ERR_DISPATCH_NO_START_DATE") || ex.getMessage().contains("ck_rcv_start_date_required"), ex.getMessage());
    }

    @Test
    void test_directSentInsert_missingOrBlankPublicTokenJtiFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        // NULL token
        DataAccessException exNull = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', NULL, CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exNull.getMessage().contains("RCV_ERR_DISPATCH_NO_TOKEN"), exNull.getMessage());

        // Blank token
        DataAccessException exBlank = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', '   ', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exBlank.getMessage().contains("RCV_ERR_DISPATCH_NO_TOKEN"), exBlank.getMessage());
    }

    @Test
    void test_directSentInsert_expiredOrPastPublicTokenExpiryFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'valid-token', CURRENT_TIMESTAMP - interval '1 hour')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(ex.getMessage().contains("RCV_ERR_DISPATCH_EXPIRY"), ex.getMessage());
    }

    @Test
    void test_directSentInsert_mismatchedCommercialTermsDigestFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        String forgedDigest = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeefdeadbeef";

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, commercial_terms_digest, public_token_jti, public_token_expires_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', ?, 'valid-token', CURRENT_TIMESTAMP + interval '7 days')",
                v2Id, seeded.rateCardId(), appId, jobId, forgedDigest));
        assertTrue(ex.getMessage().contains("RCV_ERR_TERMS_DIGEST_MISMATCH"), ex.getMessage());
    }

    @Test
    void test_directSentInsert_carryingSubsequentLifecycleEvidenceFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        // with accepted_at
        DataAccessException exAcc = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at, accepted_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'token-jti', CURRENT_TIMESTAMP + interval '7 days', CURRENT_TIMESTAMP)",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exAcc.getMessage().contains("RCV_ERR_SENT_SUBSEQUENT_EVIDENCE") || exAcc.getMessage().contains("ck_rcv_non_accepted_evidence"), exAcc.getMessage());

        // with revision_notes
        DataAccessException exRev = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at, revision_notes"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'token-jti', CURRENT_TIMESTAMP + interval '7 days', 'Revision please')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exRev.getMessage().contains("RCV_ERR_SENT_SUBSEQUENT_EVIDENCE"), exRev.getMessage());

        // with withdrawn_reason
        DataAccessException exWith = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at, withdrawn_reason"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'token-jti', CURRENT_TIMESTAMP + interval '7 days', 'Withdraw please')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exWith.getMessage().contains("RCV_ERR_SENT_SUBSEQUENT_EVIDENCE"), exWith.getMessage());

        // with superseded_at
        DataAccessException exSup = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at, superseded_at"
                        + " ) values (?, ?, 'tenant-a', 2, 'SENT', 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes', 'token-jti', CURRENT_TIMESTAMP + interval '7 days', CURRENT_TIMESTAMP)",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(exSup.getMessage().contains("RCV_ERR_SENT_SUBSEQUENT_EVIDENCE"), exSup.getMessage());
    }

    @Test
    void test_directInsert_illegalInitialStatusFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        for (String illegalStatus : new String[]{"ACCEPTED", "REVISION_REQUESTED", "WITHDRAWN", "SUPERSEDED"}) {
            DataAccessException ex = assertThrows(DataAccessException.class, () ->
                    jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                            + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                            + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                            + " start_date, end_date, max_hours, notes"
                            + " ) values (?, ?, 'tenant-a', 2, ?, 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                            + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes')",
                    v2Id, seeded.rateCardId(), illegalStatus, appId, jobId));
            assertTrue(ex.getMessage().contains("RCV_ERR_INVALID_INITIAL_STATUS"), "Expected RCV_ERR_INVALID_INITIAL_STATUS for status: " + illegalStatus + ", got: " + ex.getMessage());
        }
    }

    @Test
    void test_directInsert_nullStatusFails() {
        SeededLegacyCard seeded = seedDraftCardAndMigrateToV12();
        UUID v2Id = UUID.randomUUID();
        UUID appId = jdbcTemplate.queryForObject("select application_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());
        UUID jobId = jdbcTemplate.queryForObject("select job_id from " + SCHEMA + ".rate_card_versions where id = ?", UUID.class, seeded.versionId());

        DataAccessException ex = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".rate_card_versions ("
                        + " id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,"
                        + " application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,"
                        + " start_date, end_date, max_hours, notes"
                        + " ) values (?, ?, 'tenant-a', 2, NULL, 1, 'Recruiter', ?, 1002, ?, 'Frontend Engineer', 'Web Portal',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 85.00, '2026-04-01', '2026-10-01', 35, 'Notes')",
                v2Id, seeded.rateCardId(), appId, jobId));
        assertTrue(ex.getMessage().contains("RCV_ERR_INVALID_INITIAL_STATUS"),
                "Expected RCV_ERR_INVALID_INITIAL_STATUS for NULL status, got: " + ex.getMessage());
    }

    // ========================================================================
    // SECTION 7: DEF-37 Tests — Outbox cardVersion Preflight & Numeric Validation
    // ========================================================================

    private void runOutboxPreflightMigration(String cardVersionPayloadFragment, int cardVersionNumber, boolean expectSuccess) {
        flyway("11").migrate();

        UUID offerId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID rateCardId = UUID.randomUUID();
        int candidateId = 1003;

        jdbcTemplate.update("insert into " + SCHEMA + ".offers (id, tenant_id, application_id, candidate_id, job_id,"
                        + " creator_user_id, candidate_name, job_title, employment_type, salary, currency, status)"
                        + " values (?, 'tenant-a', ?, ?, ?, 1, 'Candidate Preflight', 'Platform Engineer', 'FULL_TIME', 120000, 'INR', 'ACCEPTED')",
                offerId, applicationId, candidateId, jobId);

        jdbcTemplate.update("insert into " + SCHEMA + ".rate_cards ("
                        + " id, tenant_id, offer_id, application_id, candidate_id, job_id, role, project,"
                        + " employment_type, billing_type, currency, rate, start_date, end_date, max_hours, notes,"
                        + " status, version, created_by_user_id, sent_at"
                        + " ) values (?, 'tenant-a', ?, ?, ?, ?, 'Platform Engineer', 'Infra',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-05-01', '2026-11-01', 40, 'Notes',"
                        + " 'SENT', 1, 1, CURRENT_TIMESTAMP)",
                rateCardId, offerId, applicationId, candidateId, jobId);

        UUID outboxId = UUID.randomUUID();
        String payloadJson = "{\"rateCardId\": \"" + rateCardId + "\""
                + (cardVersionPayloadFragment != null ? ", " + cardVersionPayloadFragment : "")
                + "}";

        jdbcTemplate.update("insert into " + SCHEMA + ".offer_outbox ("
                        + " id, tenant_id, offer_id, application_id, event_type, event_version, payload, status, next_attempt_at"
                        + " ) values (?, 'tenant-a', ?, ?, 'RateCardSent', 1, ?::jsonb, 'PENDING', CURRENT_TIMESTAMP)",
                outboxId, offerId, applicationId, payloadJson);

        if (expectSuccess) {
            flyway("12").migrate();
            Integer backfilledCardVersion = jdbcTemplate.queryForObject(
                    "select card_version from " + SCHEMA + ".offer_outbox where id = ?",
                    Integer.class, outboxId);
            assertEquals(cardVersionNumber, backfilledCardVersion);
        } else {
            Exception ex = assertThrows(Exception.class, () -> flyway("12").migrate());
            assertTrue(ex.getMessage().contains("outbox_bad_version=1"),
                    "Expected outbox_bad_version=1 in exception message, but got: " + ex.getMessage());
        }
    }

    @Test
    void test_outboxPreflight_cardVersionNull_fails() {
        runOutboxPreflightMigration("\"cardVersion\": null", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionMissing_fails() {
        runOutboxPreflightMigration(null, 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionEmptyString_fails() {
        runOutboxPreflightMigration("\"cardVersion\": \"\"", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionWhitespaceString_fails() {
        runOutboxPreflightMigration("\"cardVersion\": \"   \"", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionZero_fails() {
        runOutboxPreflightMigration("\"cardVersion\": 0", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionNegative_fails() {
        runOutboxPreflightMigration("\"cardVersion\": -1", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionMalformedString_fails() {
        runOutboxPreflightMigration("\"cardVersion\": \"abc\"", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionFloatingPoint_fails() {
        runOutboxPreflightMigration("\"cardVersion\": 1.5", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionOversized32Bit_fails() {
        // 2147483648 is Integer.MAX_VALUE + 1
        runOutboxPreflightMigration("\"cardVersion\": 2147483648", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionMassiveOverflow_fails() {
        runOutboxPreflightMigration("\"cardVersion\": \"9999999999999999999999\"", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionExtremelyLongString_fails() {
        String longDigits = "9".repeat(1000);
        runOutboxPreflightMigration("\"cardVersion\": \"" + longDigits + "\"", 1, false);
    }

    @Test
    void test_outboxPreflight_cardVersionValidMin_succeeds() {
        runOutboxPreflightMigration("\"cardVersion\": 1", 1, true);
    }

    @Test
    void test_outboxPreflight_cardVersionValidMaxNumericValidation() {
        flyway("11").migrate();

        UUID offerId = UUID.randomUUID();
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        UUID rateCardId = UUID.randomUUID();

        jdbcTemplate.update("insert into " + SCHEMA + ".offers (id, tenant_id, application_id, candidate_id, job_id,"
                        + " creator_user_id, candidate_name, job_title, employment_type, salary, currency, status)"
                        + " values (?, 'tenant-a', ?, 1004, ?, 1, 'Candidate Preflight Max', 'Platform Engineer', 'FULL_TIME', 120000, 'INR', 'ACCEPTED')",
                offerId, applicationId, jobId);

        jdbcTemplate.update("insert into " + SCHEMA + ".rate_cards ("
                        + " id, tenant_id, offer_id, application_id, candidate_id, job_id, role, project,"
                        + " employment_type, billing_type, currency, rate, start_date, end_date, max_hours, notes,"
                        + " status, version, created_by_user_id, sent_at"
                        + " ) values (?, 'tenant-a', ?, ?, 1004, ?, 'Platform Engineer', 'Infra',"
                        + " 'FREELANCER', 'HOURLY', 'INR', 95.00, '2026-05-01', '2026-11-01', 40, 'Notes',"
                        + " 'SENT', 1, 1, CURRENT_TIMESTAMP)",
                rateCardId, offerId, applicationId, jobId);

        // Insert outbox row with payload cardVersion = 2147483647 (Integer.MAX_VALUE)
        UUID outboxValidMaxId = UUID.randomUUID();
        jdbcTemplate.update("insert into " + SCHEMA + ".offer_outbox ("
                        + " id, tenant_id, offer_id, application_id, event_type, event_version, payload, status, next_attempt_at"
                        + " ) values (?, 'tenant-a', ?, ?, 'RateCardSent', 1, ?::jsonb, 'PENDING', CURRENT_TIMESTAMP)",
                outboxValidMaxId, offerId, applicationId,
                "{\"rateCardId\": \"" + rateCardId + "\", \"cardVersion\": 2147483647}");

        // Execute the exact V12 preflight query
        Integer invalidCountValidMax = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + SCHEMA + ".offer_outbox "
                        + "WHERE event_type IN ('RateCardSent', 'RateCardAccepted') "
                        + "  AND CASE "
                        + "      WHEN payload->>'cardVersion' IS NULL THEN TRUE "
                        + "      WHEN TRIM(payload->>'cardVersion') = '' THEN TRUE "
                        + "      WHEN payload->>'cardVersion' !~ '^[1-9][0-9]*$' THEN TRUE "
                        + "      WHEN length(payload->>'cardVersion') > 10 THEN TRUE "
                        + "      WHEN (payload->>'cardVersion')::bigint > 2147483647 THEN TRUE "
                        + "      ELSE FALSE "
                        + "  END",
                Integer.class);
        assertEquals(0, invalidCountValidMax, "cardVersion 2147483647 must be accepted as valid by preflight");

        // Now update payload to 2147483648 (Integer.MAX_VALUE + 1)
        jdbcTemplate.update("update " + SCHEMA + ".offer_outbox set payload = ?::jsonb where id = ?",
                "{\"rateCardId\": \"" + rateCardId + "\", \"cardVersion\": 2147483648}", outboxValidMaxId);

        Integer invalidCountOversized = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + SCHEMA + ".offer_outbox "
                        + "WHERE event_type IN ('RateCardSent', 'RateCardAccepted') "
                        + "  AND CASE "
                        + "      WHEN payload->>'cardVersion' IS NULL THEN TRUE "
                        + "      WHEN TRIM(payload->>'cardVersion') = '' THEN TRUE "
                        + "      WHEN payload->>'cardVersion' !~ '^[1-9][0-9]*$' THEN TRUE "
                        + "      WHEN length(payload->>'cardVersion') > 10 THEN TRUE "
                        + "      WHEN (payload->>'cardVersion')::bigint > 2147483647 THEN TRUE "
                        + "      ELSE FALSE "
                        + "  END",
                Integer.class);
        assertEquals(1, invalidCountOversized, "cardVersion 2147483648 must be rejected as oversized by preflight");
    }

    @Test
    void test_outboxPostflight_targetConsistencyRejectsNonPositiveCardVersion() {
        SeededLegacyCard seeded = seedLegacySentCardAndMigrateToV12();

        // 1. card_version = 0 rejected
        UUID outboxId1 = UUID.randomUUID();
        DataAccessException exZero = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".offer_outbox ("
                                + " id, tenant_id, rate_card_id, card_version, application_id, event_type, event_version, payload, status, next_attempt_at"
                                + " ) values (?, 'tenant-a', ?, 0, (select application_id from " + SCHEMA + ".offers limit 1), 'RateCardSent', 1, '{}'::jsonb, 'PENDING', CURRENT_TIMESTAMP)",
                        outboxId1, seeded.rateCardId()));
        assertTrue(exZero.getMessage().contains("ck_offer_outbox_target_consistency"), exZero.getMessage());

        // 2. card_version = -1 rejected
        UUID outboxId2 = UUID.randomUUID();
        DataAccessException exNeg = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".offer_outbox ("
                                + " id, tenant_id, rate_card_id, card_version, application_id, event_type, event_version, payload, status, next_attempt_at"
                                + " ) values (?, 'tenant-a', ?, -1, (select application_id from " + SCHEMA + ".offers limit 1), 'RateCardSent', 1, '{}'::jsonb, 'PENDING', CURRENT_TIMESTAMP)",
                        outboxId2, seeded.rateCardId()));
        assertTrue(exNeg.getMessage().contains("ck_offer_outbox_target_consistency"), exNeg.getMessage());

        // 3. card_version IS NULL for RateCardSent rejected
        UUID outboxId3 = UUID.randomUUID();
        DataAccessException exNull = assertThrows(DataAccessException.class, () ->
                jdbcTemplate.update("insert into " + SCHEMA + ".offer_outbox ("
                                + " id, tenant_id, rate_card_id, card_version, application_id, event_type, event_version, payload, status, next_attempt_at"
                                + " ) values (?, 'tenant-a', ?, NULL, (select application_id from " + SCHEMA + ".offers limit 1), 'RateCardSent', 1, '{}'::jsonb, 'PENDING', CURRENT_TIMESTAMP)",
                        outboxId3, seeded.rateCardId()));
        assertTrue(exNull.getMessage().contains("ck_offer_outbox_target_consistency"), exNull.getMessage());
    }

    // ========================================================================
    // Shared V11 legacy seeding helpers for DEF-38 / DEF-39
    // ========================================================================

    private static final String T_CREATED = "timestamptz '2026-01-01 08:00:00+00'";
    private static final String T_SENT = "timestamptz '2026-01-10 09:00:00+00'";
    private static final String T_ACCEPTED = "timestamptz '2026-01-12 10:00:00+00'";
    private static final String T_LEGACY_STAMP = "timestamptz '2026-01-15 11:00:00+00'";
    private static final String T_UPDATED = "timestamptz '2026-01-20 12:00:00+00'";

    private int nextCandidateId = 7000;

    private record LegacyCard(UUID offerId, UUID applicationId, UUID rateCardId) {}

    private static String uuidSql(UUID id) {
        return "'" + id + "'::uuid";
    }

    private UUID insertOffer(UUID applicationId, UUID jobId, int candidateId) {
        UUID offerId = UUID.randomUUID();
        jdbcTemplate.update("insert into " + SCHEMA + ".offers (id, tenant_id, application_id, candidate_id, job_id,"
                        + " creator_user_id, candidate_name, job_title, employment_type, salary, currency, status)"
                        + " values (?, 'tenant-a', ?, ?, ?, 1, 'Legacy Candidate', 'Engineer', 'FULL_TIME', 100000, 'INR', 'ACCEPTED')",
                offerId, applicationId, candidateId, jobId);
        return offerId;
    }

    /**
     * Inserts one legacy rate card at V11 (caller migrates to V11 first) with realistic
     * per-status evidence as the legacy service writes it; {@code overrides} replace or add
     * column SQL expressions.
     */
    private LegacyCard insertLegacyCardAtV11(String status, Map<String, String> overrides) {
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        int candidateId = nextCandidateId++;
        UUID offerId = insertOffer(applicationId, jobId, candidateId);
        UUID rateCardId = UUID.randomUUID();

        Map<String, String> cols = new LinkedHashMap<>();
        cols.put("id", uuidSql(rateCardId));
        cols.put("tenant_id", "'tenant-a'");
        cols.put("offer_id", uuidSql(offerId));
        cols.put("application_id", uuidSql(applicationId));
        cols.put("candidate_id", String.valueOf(candidateId));
        cols.put("job_id", uuidSql(jobId));
        cols.put("role", "'Legacy Role'");
        cols.put("project", "'Legacy Project'");
        cols.put("employment_type", "'FREELANCER'");
        cols.put("billing_type", "'HOURLY'");
        cols.put("currency", "'INR'");
        cols.put("rate", "90.00");
        cols.put("start_date", "date '2026-03-01'");
        cols.put("end_date", "date '2026-09-01'");
        cols.put("max_hours", "40");
        cols.put("notes", "'Legacy notes'");
        cols.put("status", status == null ? "NULL" : "'" + status + "'");
        cols.put("version", "1");
        cols.put("created_by_user_id", "1");
        cols.put("created_at", T_CREATED);
        cols.put("updated_at", T_UPDATED);
        cols.put("sent_at", "DRAFT".equals(status) ? "NULL" : T_SENT);
        cols.put("accepted_at", "ACCEPTED".equals(status) ? T_ACCEPTED : "NULL");
        cols.put("revision_notes", "REVISION_REQUESTED".equals(status) ? "'Please raise the rate'" : "NULL");
        cols.put("withdrawn_reason", "WITHDRAWN".equals(status) ? "'Position closed'" : "NULL");
        cols.put("superseded_at", "WITHDRAWN".equals(status) || "SUPERSEDED".equals(status) ? T_LEGACY_STAMP : "NULL");
        cols.putAll(overrides);

        jdbcTemplate.update("insert into " + SCHEMA + ".rate_cards (" + String.join(", ", cols.keySet())
                + ") values (" + String.join(", ", cols.values()) + ")");
        return new LegacyCard(offerId, applicationId, rateCardId);
    }

    /** Lets the V11 scratch schema hold statuses its own CHECK forbids (corrupt / out-of-band legacy data). */
    private void relaxLegacyStatusConstraint() {
        jdbcTemplate.execute("alter table " + SCHEMA + ".rate_cards drop constraint ck_rate_cards_status");
        jdbcTemplate.execute("alter table " + SCHEMA + ".rate_cards alter column status drop not null");
    }

    private Map<String, Object> backfilledVersion(UUID rateCardId) {
        return jdbcTemplate.queryForMap("select status, version_number, revision_notes, withdrawn_reason,"
                + " consent_statement_version, superseded_by_version_id,"
                + " sent_at is null as sent_null, accepted_at is null as accepted_null,"
                + " revision_requested_at is null as rev_null, withdrawn_at is null as withdrawn_null,"
                + " superseded_at is null as superseded_null,"
                + " sent_at = " + T_SENT + " as sent_verbatim,"
                + " accepted_at = " + T_ACCEPTED + " as accepted_verbatim,"
                + " updated_at = " + T_UPDATED + " as updated_verbatim,"
                + " revision_requested_at = updated_at as rev_from_updated,"
                + " withdrawn_at = " + T_LEGACY_STAMP + " as withdrawn_from_stamp,"
                + " withdrawn_at = updated_at as withdrawn_from_updated,"
                + " superseded_at = " + T_LEGACY_STAMP + " as superseded_from_stamp,"
                + " superseded_at = updated_at as superseded_from_updated,"
                + " reconstructed_timestamp_columns is null as marker_null,"
                + " array_to_string(reconstructed_timestamp_columns, ',') as marker"
                + " from " + SCHEMA + ".rate_card_versions where rate_card_id = ?", rateCardId);
    }

    private static String fullMessage(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            sb.append(c.getMessage()).append(" | ");
        }
        return sb.toString();
    }

    /** Runs V12 expecting the preflight to stop it, and checks nothing of V12 was left behind. */
    private String expectV12PreflightFailure() {
        Exception ex = assertThrows(Exception.class, () -> flyway("12").migrate());
        String msg = fullMessage(ex);
        assertTrue(msg.contains("V12 Preflight Failed"), msg);
        assertNull(jdbcTemplate.queryForObject("select to_regclass('" + SCHEMA + ".rate_card_versions')::text", String.class),
                "V12 must roll back completely when preflight fails");
        return msg;
    }

    private static void assertCounter(String msg, String counter, int expected) {
        assertTrue(Pattern.compile("\\b" + counter + "=" + expected + "[,\\]]").matcher(msg).find(),
                "Expected " + counter + "=" + expected + " in: " + msg);
    }

    // ========================================================================
    // SECTION 8: DEF-38 — Historical Status Backfill
    // ========================================================================

    @Test
    void test_def38_backfill_draftCarriesNoLifecycleEvidence() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("DRAFT", Map.of());
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("DRAFT", row.get("status"));
        assertEquals(true, row.get("sent_null"));
        assertEquals(true, row.get("accepted_null"));
        assertEquals(true, row.get("rev_null"));
        assertEquals(true, row.get("withdrawn_null"));
        assertEquals(true, row.get("superseded_null"));
        assertEquals(true, row.get("marker_null"));
        assertEquals(true, row.get("updated_verbatim"));
    }

    @Test
    void test_def38_backfill_sentPreservesGenuineSentAtWithoutReconstruction() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("SENT", row.get("status"));
        assertEquals(true, row.get("sent_verbatim"));
        assertEquals(true, row.get("rev_null"));
        assertEquals(true, row.get("withdrawn_null"));
        assertEquals(true, row.get("superseded_null"));
        assertEquals(true, row.get("marker_null"));
    }

    @Test
    void test_def38_backfill_revisionRequestedFlagsRevisionTimestampAsReconstructed() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("REVISION_REQUESTED", Map.of());
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("REVISION_REQUESTED", row.get("status"));
        assertEquals("Please raise the rate", row.get("revision_notes"));
        assertEquals(true, row.get("sent_verbatim"));
        assertEquals(true, row.get("rev_from_updated"));
        assertEquals("revision_requested_at", row.get("marker"));
        assertEquals(true, row.get("updated_verbatim"));
    }

    @Test
    void test_def38_backfill_acceptedKeepsGenuineAcceptedAtAndLegacyConsentMarker() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("ACCEPTED", Map.of());
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("ACCEPTED", row.get("status"));
        assertEquals(true, row.get("accepted_verbatim"));
        assertEquals(true, row.get("sent_verbatim"));
        assertEquals("LEGACY_UNRECORDED_PRE_V12", row.get("consent_statement_version"));
        assertEquals(true, row.get("marker_null"));
    }

    @Test
    void test_def38_backfill_withdrawnUsesLegacyWithdrawStampAsGenuineWithdrawnAt() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("WITHDRAWN", Map.of());
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("WITHDRAWN", row.get("status"));
        assertEquals("Position closed", row.get("withdrawn_reason"));
        assertEquals(true, row.get("withdrawn_from_stamp"));
        assertEquals(true, row.get("superseded_null"), "legacy withdraw stamp must not become superseded evidence");
        assertEquals(true, row.get("marker_null"));
    }

    @Test
    void test_def38_backfill_withdrawnWithoutStampFlagsWithdrawnAtAsReconstructed() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("WITHDRAWN", Map.of("superseded_at", "NULL"));
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("WITHDRAWN", row.get("status"));
        assertEquals(true, row.get("withdrawn_from_updated"));
        assertEquals("withdrawn_at", row.get("marker"));
    }

    @Test
    void test_def38_backfill_withdrawnBeforeDispatchWithoutStartDateSucceeds() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("WITHDRAWN", Map.of("sent_at", "NULL", "start_date", "NULL", "end_date", "NULL"));
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("WITHDRAWN", row.get("status"));
        assertEquals(true, row.get("sent_null"));
    }

    @Test
    void test_def38_backfill_withdrawnAfterRevisionKeepsRevisionNotes() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("WITHDRAWN", Map.of("revision_notes", "'Counter-offer'"));
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("Counter-offer", row.get("revision_notes"));
        assertEquals(true, row.get("rev_null"), "no revision timestamp is invented for a withdrawn card");
    }

    @Test
    void test_def38_backfill_supersededWithStampIsMappedAsGenuine() {
        flyway("11").migrate();
        relaxLegacyStatusConstraint();
        LegacyCard card = insertLegacyCardAtV11("SUPERSEDED", Map.of());
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("SUPERSEDED", row.get("status"));
        assertEquals(true, row.get("superseded_from_stamp"));
        assertNull(row.get("superseded_by_version_id"));
        assertEquals(true, row.get("withdrawn_null"));
        assertEquals(true, row.get("marker_null"));
    }

    @Test
    void test_def38_backfill_supersededWithoutStampFlagsSupersededAtAsReconstructed() {
        flyway("11").migrate();
        relaxLegacyStatusConstraint();
        LegacyCard card = insertLegacyCardAtV11("SUPERSEDED", Map.of("superseded_at", "NULL"));
        flyway("12").migrate();

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("SUPERSEDED", row.get("status"));
        assertEquals(true, row.get("superseded_from_updated"));
        assertEquals("superseded_at", row.get("marker"));
    }

    @Test
    void test_def38_backfill_allSixStatusesInOneMigration() {
        flyway("11").migrate();
        relaxLegacyStatusConstraint();
        Map<String, LegacyCard> cards = new LinkedHashMap<>();
        for (String status : List.of("DRAFT", "SENT", "REVISION_REQUESTED", "ACCEPTED", "WITHDRAWN", "SUPERSEDED")) {
            cards.put(status, insertLegacyCardAtV11(status, Map.of()));
        }
        flyway("12").migrate();

        assertEquals(6, jdbcTemplate.queryForObject("select count(*) from " + SCHEMA + ".rate_card_versions", Integer.class));
        cards.forEach((status, card) -> {
            Map<String, Object> row = backfilledVersion(card.rateCardId());
            assertEquals(status, row.get("status"));
            assertEquals(1, row.get("version_number"));
        });
        assertEquals(0, jdbcTemplate.queryForObject(
                "select count(*) from " + SCHEMA + ".rate_cards where current_version_id is null", Integer.class));
    }

    private record BadHistoryCase(String label, String status, Map<String, String> overrides, String counter) {}

    @Test
    void test_def38_preflight_rejectsUnsupportedAndNullStatuses() {
        List<BadHistoryCase> cases = List.of(
                new BadHistoryCase("unknown", "ARCHIVED", Map.of(), "invalid_status"),
                new BadHistoryCase("lowercase", "sent", Map.of(), "invalid_status"),
                new BadHistoryCase("padded", " SENT", Map.of(), "invalid_status"),
                new BadHistoryCase("empty", "", Map.of(), "invalid_status"),
                new BadHistoryCase("sql-null", null, Map.of(), "invalid_status"));
        for (BadHistoryCase c : cases) {
            dropScratchSchema();
            flyway("11").migrate();
            relaxLegacyStatusConstraint();
            insertLegacyCardAtV11(c.status(), c.overrides());
            String msg = expectV12PreflightFailure();
            assertCounter(msg, c.counter(), 1);
        }
    }

    @Test
    void test_def38_preflight_rejectsEvidenceFromUnreachedLifecycleStages() {
        List<BadHistoryCase> cases = List.of(
                new BadHistoryCase("draft+sent_at", "DRAFT", Map.of("sent_at", T_SENT), "invalid_status_evidence"),
                new BadHistoryCase("draft+withdrawn_reason", "DRAFT", Map.of("withdrawn_reason", "'x'"), "invalid_status_evidence"),
                new BadHistoryCase("sent+accepted_at", "SENT", Map.of("accepted_at", T_ACCEPTED), "invalid_status_evidence"),
                new BadHistoryCase("sent+revision_notes", "SENT", Map.of("revision_notes", "'stale'"), "invalid_status_evidence"),
                new BadHistoryCase("sent+superseded_at", "SENT", Map.of("superseded_at", T_LEGACY_STAMP), "invalid_status_evidence"),
                new BadHistoryCase("revision+withdrawn_reason", "REVISION_REQUESTED", Map.of("withdrawn_reason", "'x'"), "invalid_status_evidence"),
                new BadHistoryCase("accepted+withdrawn_reason", "ACCEPTED", Map.of("withdrawn_reason", "'x'"), "invalid_status_evidence"),
                new BadHistoryCase("accepted+revision_notes", "ACCEPTED", Map.of("revision_notes", "'x'"), "invalid_status_evidence"),
                new BadHistoryCase("withdrawn+accepted_at", "WITHDRAWN", Map.of("accepted_at", T_ACCEPTED), "invalid_status_evidence"),
                new BadHistoryCase("superseded+withdrawn_reason", "SUPERSEDED", Map.of("withdrawn_reason", "'x'"), "invalid_status_evidence"));
        for (BadHistoryCase c : cases) {
            dropScratchSchema();
            flyway("11").migrate();
            relaxLegacyStatusConstraint();
            insertLegacyCardAtV11(c.status(), c.overrides());
            String msg = expectV12PreflightFailure();
            assertCounter(msg, c.counter(), 1);
        }
    }

    @Test
    void test_def38_preflight_rejectsMissingRequiredStatusEvidence() {
        List<BadHistoryCase> cases = List.of(
                new BadHistoryCase("revision-null-notes", "REVISION_REQUESTED", Map.of("revision_notes", "NULL"), "missing_status_evidence"),
                new BadHistoryCase("revision-blank-notes", "REVISION_REQUESTED", Map.of("revision_notes", "'   '"), "missing_status_evidence"),
                new BadHistoryCase("withdrawn-null-reason", "WITHDRAWN", Map.of("withdrawn_reason", "NULL"), "missing_status_evidence"),
                new BadHistoryCase("superseded-no-start", "SUPERSEDED", Map.of("start_date", "NULL", "end_date", "NULL"), "missing_start_date"),
                new BadHistoryCase("dispatched-withdrawn-no-start", "WITHDRAWN", Map.of("start_date", "NULL", "end_date", "NULL"), "missing_start_date"));
        for (BadHistoryCase c : cases) {
            dropScratchSchema();
            flyway("11").migrate();
            relaxLegacyStatusConstraint();
            insertLegacyCardAtV11(c.status(), c.overrides());
            String msg = expectV12PreflightFailure();
            assertCounter(msg, c.counter(), 1);
        }
    }

    @Test
    void test_def38_backfill_dispatchedCardWithoutSentAtGetsAFlaggedReconstructedSendTime() {
        flyway("11").migrate();
        relaxLegacyStatusConstraint();
        Map<String, String> expectedMarker = new LinkedHashMap<>();
        Map<String, LegacyCard> cards = new LinkedHashMap<>();
        for (String status : List.of("SENT", "ACCEPTED", "SUPERSEDED", "REVISION_REQUESTED")) {
            cards.put(status, insertLegacyCardAtV11(status, Map.of("sent_at", "NULL")));
        }
        expectedMarker.put("SENT", "sent_at");
        expectedMarker.put("ACCEPTED", "sent_at");
        expectedMarker.put("SUPERSEDED", "sent_at");
        expectedMarker.put("REVISION_REQUESTED", "sent_at,revision_requested_at");
        // A card withdrawn before dispatch has no send time to reconstruct.
        LegacyCard unsentWithdrawn = insertLegacyCardAtV11("WITHDRAWN", Map.of("sent_at", "NULL"));
        flyway("12").migrate();

        cards.forEach((status, card) -> {
            Map<String, Object> row = backfilledVersion(card.rateCardId());
            assertEquals(status, row.get("status"));
            assertEquals(false, row.get("sent_null"), status);
            assertEquals(true, jdbcTemplate.queryForObject("select sent_at = updated_at from " + SCHEMA
                    + ".rate_card_versions where rate_card_id = ?", Boolean.class, card.rateCardId()), status);
            assertEquals(expectedMarker.get(status), row.get("marker"), status);
        });
        Map<String, Object> withdrawn = backfilledVersion(unsentWithdrawn.rateCardId());
        assertEquals(true, withdrawn.get("sent_null"));
        assertEquals(true, withdrawn.get("marker_null"));
    }

    @Test
    void test_def38_reconstructionMarkerIsImmutableAfterBackfill() {
        flyway("11").migrate();
        LegacyCard revised = insertLegacyCardAtV11("REVISION_REQUESTED", Map.of());
        LegacyCard sent = insertLegacyCardAtV11("SENT", Map.of());
        flyway("12").migrate();

        DataAccessException exClear = assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set reconstructed_timestamp_columns = NULL where rate_card_id = ?",
                revised.rateCardId()));
        assertTrue(exClear.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE"), exClear.getMessage());

        DataAccessException exForge = assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "update " + SCHEMA + ".rate_card_versions set reconstructed_timestamp_columns = ARRAY['withdrawn_at'] where rate_card_id = ?",
                sent.rateCardId()));
        assertTrue(exForge.getMessage().contains("RCV_ERR_IDENTITY_IMMUTABLE"), exForge.getMessage());
    }

    @Test
    void test_def38_reconstructionMarkerCannotBeSetOnInsert() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        flyway("12").migrate();

        DataAccessException ex = assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions (id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id, role, employment_type, billing_type,"
                        + " currency, rate, start_date, reconstructed_timestamp_columns)"
                        + " values (?, ?, 'tenant-a', 2, 'DRAFT', 1, ?, 1, ?, 'Role', 'FREELANCER', 'HOURLY', 'INR', 90.00,"
                        + " '2026-03-01', ARRAY['revision_requested_at'])",
                UUID.randomUUID(), card.rateCardId(), card.applicationId(), UUID.randomUUID()));
        assertTrue(ex.getMessage().contains("RCV_ERR_RECONSTRUCTION_MARKER_PROHIBITED"), ex.getMessage());
    }

    @Test
    void test_def38_reconstructionMarkerCheckRejectsInvalidValuesWhenTriggerDisabled() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("REVISION_REQUESTED", Map.of());
        flyway("12").migrate();

        try {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions disable trigger trg_rcv_protect");
            for (String value : List.of("ARRAY['updated_at']", "ARRAY['withdrawn_at']", "'{}'::text[]",
                    "ARRAY[NULL]::text[]", "ARRAY['revision_requested_at', NULL]")) {
                DataAccessException ex = assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                        "update " + SCHEMA + ".rate_card_versions set reconstructed_timestamp_columns = " + value
                                + " where rate_card_id = ?", card.rateCardId()));
                assertTrue(ex.getMessage().contains("ck_rcv_reconstructed_timestamps"), value + " -> " + ex.getMessage());
            }
        } finally {
            jdbcTemplate.execute("alter table " + SCHEMA + ".rate_card_versions enable trigger trg_rcv_protect");
        }
    }

    @Test
    void test_def38_reconstructedRevisionRowCanBeWithdrawnAndKeepsMarker() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("REVISION_REQUESTED", Map.of());
        flyway("12").migrate();

        int updated = jdbcTemplate.update("update " + SCHEMA + ".rate_card_versions set status = 'WITHDRAWN',"
                + " withdrawn_reason = 'Closed after revision' where rate_card_id = ?", card.rateCardId());
        assertEquals(1, updated);

        Map<String, Object> row = backfilledVersion(card.rateCardId());
        assertEquals("WITHDRAWN", row.get("status"));
        assertEquals("revision_requested_at", row.get("marker"));
        assertEquals(false, row.get("withdrawn_null"));
        assertEquals(false, jdbcTemplate.queryForObject("select withdrawn_at = " + T_UPDATED + " from " + SCHEMA
                        + ".rate_card_versions where rate_card_id = ?", Boolean.class, card.rateCardId()),
                "runtime withdrawal time is genuine, not reconstructed from legacy updated_at");
    }

    // ========================================================================
    // SECTION 9: DEF-39 — Outbox Tuple Preflight (rate_card_id, card_version, application_id, tenant_id)
    // ========================================================================

    private UUID insertOutbox(UUID offerId, String tenantSql, String applicationSql, String eventType, String payloadJson) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("insert into " + SCHEMA + ".offer_outbox (id, tenant_id, offer_id, application_id,"
                        + " event_type, event_version, payload, status, next_attempt_at)"
                        + " values (?, " + tenantSql + ", ?, " + applicationSql + ", ?, 1, ?::jsonb, 'PENDING', CURRENT_TIMESTAMP)",
                id, offerId, eventType, payloadJson);
        return id;
    }

    private static String payload(String rateCardId, String cardVersionJson, String applicationIdJson) {
        return "{\"rateCardId\": \"" + rateCardId + "\", \"cardVersion\": " + cardVersionJson
                + (applicationIdJson != null ? ", \"applicationId\": " + applicationIdJson : "") + "}";
    }

    private void assertTupleResolved(UUID outboxId, LegacyCard card) {
        assertEquals(1, jdbcTemplate.queryForObject("select count(*) from " + SCHEMA + ".offer_outbox o"
                        + " join " + SCHEMA + ".rate_card_versions v on v.rate_card_id = o.rate_card_id"
                        + " and v.version_number = o.card_version and v.application_id = o.application_id"
                        + " and v.tenant_id = o.tenant_id where o.id = ? and o.rate_card_id = ?",
                Integer.class, outboxId, card.rateCardId()));
    }

    @Test
    void test_def39_validTupleWithFullPayloadSucceeds() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        UUID outboxId = insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardSent",
                payload(card.rateCardId().toString(), "1", "\"" + card.applicationId() + "\""));
        flyway("12").migrate();
        assertTupleResolved(outboxId, card);
    }

    @Test
    void test_def39_validTupleWithUppercaseIdsSucceeds() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("ACCEPTED", Map.of());
        UUID outboxId = insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardAccepted",
                payload(card.rateCardId().toString().toUpperCase(), "\"1\"",
                        "\"" + card.applicationId().toString().toUpperCase() + "\""));
        flyway("12").migrate();
        assertTupleResolved(outboxId, card);
    }

    @Test
    void test_def39_nonRateCardEventsAreNotTupleValidated() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        UUID outboxId = insertOutbox(card.offerId(), "'tenant-a'", uuidSql(UUID.randomUUID()), "OfferAccepted", "{}");
        flyway("12").migrate();
        assertEquals(true, jdbcTemplate.queryForObject("select rate_card_id is null and card_version is null from "
                + SCHEMA + ".offer_outbox where id = ?", Boolean.class, outboxId));
    }

    @Test
    void test_def39_applicationMismatchInColumnFails() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        insertOutbox(card.offerId(), "'tenant-a'", uuidSql(UUID.randomUUID()), "RateCardSent",
                payload(card.rateCardId().toString(), "1", null));
        String msg = expectV12PreflightFailure();
        assertCounter(msg, "outbox_app_mismatch", 1);
        assertCounter(msg, "outbox_tuple_unresolved", 1);
        assertCounter(msg, "outbox_tenant_mismatch", 0);
        assertCounter(msg, "outbox_missing_parent", 0);
    }

    @Test
    void test_def39_applicationMismatchInPayloadFails() {
        for (String appJson : List.of("\"" + UUID.randomUUID() + "\"", "null", "\"not-a-uuid\"", "42")) {
            dropScratchSchema();
            flyway("11").migrate();
            LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
            insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardSent",
                    payload(card.rateCardId().toString(), "1", appJson));
            String msg = expectV12PreflightFailure();
            assertCounter(msg, "outbox_app_mismatch", 1);
            assertCounter(msg, "outbox_tuple_unresolved", 1);
        }
    }

    @Test
    void test_def39_tenantMismatchFails() {
        for (String tenant : List.of("'tenant-b'", "'TENANT-A'", "'tenant-a '")) {
            dropScratchSchema();
            flyway("11").migrate();
            LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
            insertOutbox(card.offerId(), tenant, uuidSql(card.applicationId()), "RateCardSent",
                    payload(card.rateCardId().toString(), "1", null));
            String msg = expectV12PreflightFailure();
            assertCounter(msg, "outbox_tenant_mismatch", 1);
            assertCounter(msg, "outbox_tuple_unresolved", 1);
            assertCounter(msg, "outbox_app_mismatch", 0);
        }
    }

    @Test
    void test_def39_cardVersionWithNoBackfilledVersionFails() {
        // A card reissued to v2 before V12: its first RateCardSent names v1, whose terms were
        // overwritten in legacy rate_cards and are not invented by the backfill.
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of("version", "2"));
        insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardSent",
                payload(card.rateCardId().toString(), "1", null));
        String msg = expectV12PreflightFailure();
        assertCounter(msg, "outbox_version_orphan", 1);
        assertCounter(msg, "outbox_tuple_unresolved", 1);
        assertCounter(msg, "outbox_bad_version", 0);
    }

    @Test
    void test_versioning_legacyReissuedCardKeepsItsCurrentVersionNumber() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("ACCEPTED", Map.of("version", "3"));
        UUID outboxId = insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardAccepted",
                payload(card.rateCardId().toString(), "3", null));
        flyway("12").migrate();

        assertEquals(List.of(3), jdbcTemplate.queryForList(
                "select version_number from " + SCHEMA + ".rate_card_versions where rate_card_id = ?",
                Integer.class, card.rateCardId()), "one row, labelled with the version the terms really are");
        assertEquals(true, jdbcTemplate.queryForObject("select rc.current_version_id = v.id from " + SCHEMA
                        + ".rate_cards rc join " + SCHEMA + ".rate_card_versions v on v.rate_card_id = rc.id"
                        + " where rc.id = ?", Boolean.class, card.rateCardId()));
        assertTupleResolved(outboxId, card);
    }

    @Test
    void test_versioning_backfilledHistoryIsUniquePerCardAndVersion() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of("version", "2"));
        flyway("12").migrate();
        UUID versionId = jdbcTemplate.queryForObject("select id from " + SCHEMA
                + ".rate_card_versions where rate_card_id = ?", UUID.class, card.rateCardId());
        jdbcTemplate.update("update " + SCHEMA + ".rate_card_versions set public_token_jti = 'jti',"
                + " public_token_expires_at = current_timestamp + interval '7 days' where id = ?", versionId);

        // A second row claiming the same (card, version) is refused even on the direct-insert path.
        DataAccessException ex = assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "insert into " + SCHEMA + ".rate_card_versions (id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id, role, employment_type,"
                        + " billing_type, currency, rate, start_date) select ?, rate_card_id, tenant_id, 2, 'DRAFT',"
                        + " 1, application_id, candidate_id, job_id, role, employment_type, billing_type, currency,"
                        + " rate, start_date from " + SCHEMA + ".rate_card_versions where id = ?",
                UUID.randomUUID(), versionId));
        assertTrue(ex.getMessage().contains("uq_rcv_card_version"), ex.getMessage()); // or ..._app_tenant
    }

    @Test
    void test_def39_orphanedRateCardIdFails() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardSent",
                payload(UUID.randomUUID().toString(), "1", null));
        String msg = expectV12PreflightFailure();
        assertCounter(msg, "outbox_missing_parent", 1);
        assertCounter(msg, "outbox_tuple_unresolved", 1);
    }

    @Test
    void test_def39_sqlNullApplicationIdCannotBypassValidation() {
        flyway("11").migrate();
        jdbcTemplate.execute("alter table " + SCHEMA + ".offer_outbox alter column application_id drop not null");
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        insertOutbox(card.offerId(), "'tenant-a'", "NULL", "RateCardSent",
                payload(card.rateCardId().toString(), "1", null));
        String msg = expectV12PreflightFailure();
        assertCounter(msg, "outbox_app_mismatch", 1);
        assertCounter(msg, "outbox_tuple_unresolved", 1);
    }

    @Test
    void test_def39_sqlNullTenantIdCannotBypassValidation() {
        flyway("11").migrate();
        jdbcTemplate.execute("alter table " + SCHEMA + ".offer_outbox alter column tenant_id drop not null");
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        insertOutbox(card.offerId(), "NULL", uuidSql(card.applicationId()), "RateCardSent",
                payload(card.rateCardId().toString(), "1", null));
        String msg = expectV12PreflightFailure();
        assertCounter(msg, "outbox_tenant_mismatch", 1);
        assertCounter(msg, "outbox_tuple_unresolved", 1);
    }

    @Test
    void test_def39_sqlNullOrMissingTupleKeysAreUnresolved() {
        // JSON null / missing rateCardId and cardVersion: counted, never silently skipped.
        for (String json : List.of("{\"rateCardId\": null, \"cardVersion\": 1}", "{\"cardVersion\": 1}",
                "{\"rateCardId\": \"%s\", \"cardVersion\": null}", "{\"rateCardId\": \"%s\"}")) {
            dropScratchSchema();
            flyway("11").migrate();
            LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
            insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardSent",
                    json.replace("%s", card.rateCardId().toString()));
            String msg = expectV12PreflightFailure();
            assertCounter(msg, "outbox_tuple_unresolved", 1);
        }
    }

    @Test
    void test_def39_duplicateTupleFails() {
        flyway("11").migrate();
        LegacyCard card = insertLegacyCardAtV11("SENT", Map.of());
        UUID secondOffer = insertOffer(card.applicationId(), UUID.randomUUID(), nextCandidateId++);
        String json = payload(card.rateCardId().toString(), "1", null);
        insertOutbox(card.offerId(), "'tenant-a'", uuidSql(card.applicationId()), "RateCardSent", json);
        insertOutbox(secondOffer, "'tenant-a'", uuidSql(card.applicationId()), "RateCardSent", json);
        String msg = expectV12PreflightFailure();
        assertCounter(msg, "outbox_duplicate_tuple", 1);
        assertCounter(msg, "outbox_tuple_unresolved", 0);
    }
}
