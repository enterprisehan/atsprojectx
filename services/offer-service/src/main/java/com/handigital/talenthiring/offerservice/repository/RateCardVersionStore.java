package com.handigital.talenthiring.offerservice.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Writes the immutable rate_card_versions history (V12) alongside the rate_cards
 * head row. Plain JDBC on purpose: the V12 triggers own several columns
 * (sent_at, accepted_at, the commercial-terms digest, every lifecycle
 * timestamp), so an entity would hold stale values for them.
 *
 * <p>Terms are always copied from the rate_cards row in SQL, never re-sent from
 * Java, so a version cannot disagree with the head it was taken from. The caller
 * must flush the RateCard first and call these inside its transaction. Each
 * method expects exactly one row; anything else means the head and its history
 * have drifted, which is a bug, not a request error.
 */
@Repository
public class RateCardVersionStore {

    private static final String COPY_COLUMNS = """
            id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,
            application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency, rate,
            start_date, end_date, max_hours, notes, public_token_jti, public_token_expires_at""";

    private final JdbcTemplate jdbcTemplate;

    public RateCardVersionStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Version 1 of a new card, in DRAFT, under the id the card already points at. */
    public void insertDraft(UUID rateCardId, Integer actorUserId, String actorName) {
        expectOne(jdbcTemplate.update("insert into rate_card_versions (" + COPY_COLUMNS + ")"
                        + " select rc.current_version_id, rc.id, rc.tenant_id, rc.version, 'DRAFT', ?, ?,"
                        + " rc.application_id, rc.candidate_id, rc.job_id, rc.role, rc.project, rc.employment_type,"
                        + " rc.billing_type, rc.currency, rc.rate, rc.start_date, rc.end_date, rc.max_hours, rc.notes,"
                        + " null, null from rate_cards rc where rc.id = ?",
                actorUserId, actorName, rateCardId), "insert draft", rateCardId);
    }

    /** DRAFT -> DRAFT: the current draft takes the head's edited terms. */
    public void syncDraftTerms(UUID rateCardId) {
        expectOne(jdbcTemplate.update("update rate_card_versions v set role = rc.role, project = rc.project,"
                        + " employment_type = rc.employment_type, billing_type = rc.billing_type,"
                        + " currency = rc.currency, rate = rc.rate, start_date = rc.start_date,"
                        + " end_date = rc.end_date, max_hours = rc.max_hours, notes = rc.notes"
                        + " from rate_cards rc where rc.id = ? and v.id = rc.current_version_id and v.status = 'DRAFT'",
                rateCardId), "sync draft terms", rateCardId);
    }

    /** DRAFT -> SENT. The trigger stamps sent_at and computes the terms digest. */
    public void dispatch(UUID rateCardId, String tokenJti, OffsetDateTime tokenExpiresAt) {
        expectOne(jdbcTemplate.update("update rate_card_versions v set status = 'SENT', public_token_jti = ?,"
                        + " public_token_expires_at = ?"
                        + " from rate_cards rc where rc.id = ? and v.id = rc.current_version_id and v.status = 'DRAFT'",
                tokenJti, tokenExpiresAt, rateCardId), "dispatch", rateCardId);
    }

    /**
     * REVISION_REQUESTED -> reissue: the head (already pointing at its new
     * version id, with the bumped version number and edited terms) is inserted
     * as a SENT version, then the old version is superseded by it.
     */
    public void reissue(UUID rateCardId, UUID previousVersionId, Integer actorUserId, String actorName,
                        String tokenJti, OffsetDateTime tokenExpiresAt) {
        expectOne(jdbcTemplate.update("insert into rate_card_versions (" + COPY_COLUMNS + ")"
                        + " select rc.current_version_id, rc.id, rc.tenant_id, rc.version, 'SENT', ?, ?,"
                        + " rc.application_id, rc.candidate_id, rc.job_id, rc.role, rc.project, rc.employment_type,"
                        + " rc.billing_type, rc.currency, rc.rate, rc.start_date, rc.end_date, rc.max_hours, rc.notes,"
                        + " ?, ? from rate_cards rc where rc.id = ?",
                actorUserId, actorName, tokenJti, tokenExpiresAt, rateCardId), "insert reissued version", rateCardId);
        expectOne(jdbcTemplate.update("update rate_card_versions set status = 'SUPERSEDED',"
                        + " superseded_by_version_id = (select current_version_id from rate_cards where id = ?)"
                        + " where id = ? and rate_card_id = ? and status = 'REVISION_REQUESTED'",
                rateCardId, previousVersionId, rateCardId), "supersede previous version", rateCardId);
    }

    /** (DRAFT | SENT | REVISION_REQUESTED) -> WITHDRAWN. */
    public void withdraw(UUID rateCardId, String reason, Integer actorUserId, String actorName) {
        expectOne(jdbcTemplate.update("update rate_card_versions v set status = 'WITHDRAWN', withdrawn_reason = ?,"
                        + " withdrawn_by_user_id = ?, withdrawn_by_name = ?"
                        + " from rate_cards rc where rc.id = ? and v.id = rc.current_version_id",
                reason, actorUserId, actorName, rateCardId), "withdraw", rateCardId);
    }

    /** SENT -> REVISION_REQUESTED, recorded by staff on the candidate's behalf. */
    public void requestRevision(UUID rateCardId, String notes, Integer actorUserId, String actorName) {
        expectOne(jdbcTemplate.update("update rate_card_versions v set status = 'REVISION_REQUESTED',"
                        + " revision_notes = ?, revision_requested_by_user_id = ?, revision_requested_by_name = ?"
                        + " from rate_cards rc where rc.id = ? and v.id = rc.current_version_id and v.status = 'SENT'",
                notes, actorUserId, actorName, rateCardId), "request revision", rateCardId);
    }

    /** SENT -> ACCEPTED with the acceptance evidence. The trigger stamps accepted_at and checks the digest. */
    public void accept(UUID rateCardId, AcceptanceEvidence evidence) {
        expectOne(jdbcTemplate.update("update rate_card_versions v set status = 'ACCEPTED',"
                        + " candidate_signature_name = ?, candidate_ip = ?, candidate_user_agent = ?,"
                        + " consent_statement_version = ?, consent_statement_text = ?, consent_statement_digest = ?"
                        + " from rate_cards rc where rc.id = ? and v.id = rc.current_version_id and v.status = 'SENT'",
                evidence.signatureName(), evidence.ip(), evidence.userAgent(), evidence.consentVersion(),
                evidence.consentText(), evidence.consentDigest(), rateCardId), "accept", rateCardId);
    }

    /** The version number of the card's current version (outbox events reference this exact row). */
    public int currentVersionNumber(UUID rateCardId) {
        Integer number = jdbcTemplate.queryForObject("select v.version_number from rate_card_versions v"
                + " join rate_cards rc on v.id = rc.current_version_id where rc.id = ?", Integer.class, rateCardId);
        if (number == null) {
            throw new IllegalStateException("Rate card " + rateCardId + " has no current version.");
        }
        return number;
    }

    public record VersionTokenInfo(UUID versionId, int versionNumber, String status, String tokenJti, OffsetDateTime tokenExpiresAt) {
    }

    /** Token and status information from the card's current version row. */
    public Optional<VersionTokenInfo> findCurrentVersionTokenInfo(UUID rateCardId, String tenantId) {
        List<VersionTokenInfo> list = jdbcTemplate.query(
                "select v.id, v.version_number, v.status, v.public_token_jti, v.public_token_expires_at"
                        + " from rate_card_versions v join rate_cards rc on v.id = rc.current_version_id"
                        + " where rc.id = ? and rc.tenant_id = ?",
                (rs, rowNum) -> new VersionTokenInfo(
                        (UUID) rs.getObject("id"),
                        rs.getInt("version_number"),
                        rs.getString("status"),
                        rs.getString("public_token_jti"),
                        rs.getObject("public_token_expires_at", OffsetDateTime.class)),
                rateCardId, tenantId);
        return list.isEmpty() ? Optional.empty() : Optional.of(list.getFirst());
    }

    private static void expectOne(int rows, String action, UUID rateCardId) {
        if (rows != 1) {
            throw new IllegalStateException("Rate card " + rateCardId + ": " + action + " touched " + rows
                    + " version rows, expected 1. rate_cards and rate_card_versions are out of step.");
        }
    }

    /** What an ACCEPTED version must carry (ck_rcv_accepted_evidence and the V12 trigger). */
    public record AcceptanceEvidence(String signatureName, String ip, String userAgent, String consentVersion,
                                     String consentText, String consentDigest) {
    }
}
