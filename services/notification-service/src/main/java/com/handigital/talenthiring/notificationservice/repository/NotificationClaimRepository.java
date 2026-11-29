package com.handigital.talenthiring.notificationservice.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The dispatcher's claim: moves one notification to PROCESSING in a single
 * statement, so exactly one dispatcher — in any thread, any JVM — wins it.
 *
 * Claimable means either
 *   QUEUED and due (next_attempt_at <= now) — a retry is never claimed early; or
 *   PROCESSING with a claim older than the claim timeout (updated_at, which
 *   every claim sets, <= staleBefore) — its dispatcher died or hung, so the
 *   claim is taken over ("reclaimed"). A younger PROCESSING row is left alone.
 *
 * The candidate row is locked FOR UPDATE SKIP LOCKED, so concurrent claimants
 * skip a row another one is claiming instead of claiming it twice; Postgres
 * re-checks the conditions on the locked row version. The claim rewrites
 * updated_at, so a reclaimed row is fresh again and cannot be reclaimed a
 * second time until another timeout passes.
 *
 * Plain SQL because it needs UPDATE ... RETURNING and FOR UPDATE SKIP LOCKED,
 * which JPQL cannot express. Must run inside the caller's transaction.
 */
@Repository
public class NotificationClaimRepository {

    /** The claimed notification's identity; reclaimed when it was a stale PROCESSING claim. */
    public record Claimed(UUID notificationId, String tenantId, boolean reclaimed) {
    }

    /** Parameters: now (due time), staleBefore (claim-timeout cut-off). */
    private static final String CLAIMABLE = " ((status = 'QUEUED' and next_attempt_at <= ?)"
            + " or (status = 'PROCESSING' and updated_at <= ?))";

    private static final RowMapper<Claimed> CLAIMED = (rs, row) -> new Claimed(
            rs.getObject("id", UUID.class), rs.getString("tenant_id"),
            "PROCESSING".equals(rs.getString("previous_status")));

    private final JdbcTemplate jdbcTemplate;

    public NotificationClaimRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Claims this tenant's notification if, and only if, it is claimable now. */
    public Optional<Claimed> claim(String tenantId, UUID notificationId, OffsetDateTime now, OffsetDateTime staleBefore) {
        return single(jdbcTemplate.query("""
                        with picked as (
                            select id, status from notifications
                            where tenant_id = ? and id = ? and""" + CLAIMABLE + """

                            for update skip locked)
                        update notifications n set status = 'PROCESSING', updated_at = ?
                        from picked where n.id = picked.id
                        returning n.id, n.tenant_id, picked.status as previous_status""",
                CLAIMED, tenantId, notificationId, now, staleBefore, now));
    }

    /** Claims the oldest claimable notification of any tenant, skipping rows another dispatcher holds. */
    public Optional<Claimed> claimNext(OffsetDateTime now, OffsetDateTime staleBefore) {
        return single(jdbcTemplate.query("""
                        with picked as (
                            select id, status from notifications
                            where""" + CLAIMABLE + """

                            order by created_at, id
                            limit 1
                            for update skip locked)
                        update notifications n set status = 'PROCESSING', updated_at = ?
                        from picked where n.id = picked.id
                        returning n.id, n.tenant_id, picked.status as previous_status""",
                CLAIMED, now, staleBefore, now));
    }

    private static Optional<Claimed> single(List<Claimed> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }
}
