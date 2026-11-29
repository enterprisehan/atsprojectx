package com.handigital.talenthiring.offerservice.testsupport;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Statement;
import java.util.UUID;

/**
 * Test-only plumbing for the V12 rate-card history.
 *
 * <p>rate_card_versions refuses DELETE and TRUNCATE (by design), and rate_cards
 * now points at it with a composite foreign key, so a test can neither clean up
 * cards nor seed one in an arbitrary state through the normal path. Both helpers
 * set {@code session_replication_role = replica} with SET LOCAL, inside one
 * transaction, so triggers are bypassed only for that transaction and the
 * setting can never leak onto a pooled connection. CHECK constraints still apply.
 */
public final class RateCardTestData {

    private RateCardTestData() {
    }

    /** Removes every rate card, its versions, events and rate-card outbox rows. */
    public static void deleteAllRateCards(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("set local session_replication_role = replica");
                statement.execute("delete from offer_outbox where rate_card_id is not null");
                statement.execute("delete from rate_card_events");
                statement.execute("update rate_card_versions set superseded_by_version_id = null");
                statement.execute("delete from rate_card_versions");
                statement.execute("delete from rate_cards");
                connection.commit();
            } catch (RuntimeException | java.sql.SQLException exception) {
                connection.rollback();
                throw exception;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
            return null;
        });
    }

    /**
     * The id of a rate card (version 1) under {@code offerId}, creating it if the
     * offer has none yet. Raw rate-card outbox rows need it: V12 ties them to
     * (rate_card_id, card_version = 1, application_id, tenant_id) of an existing
     * version. The card is WITHDRAWN so it occupies neither live-card index, and
     * several offers of one candidate can each have one.
     */
    public static UUID cardForOffer(JdbcTemplate jdbcTemplate, UUID offerId) {
        java.util.List<UUID> existing = jdbcTemplate.queryForList(
                "select id from rate_cards where offer_id = ?", UUID.class, offerId);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        UUID cardId = UUID.randomUUID();
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("set local session_replication_role = replica");
                statement.execute("""
                        insert into rate_cards (id, tenant_id, offer_id, application_id, candidate_id, job_id, role,
                                                employment_type, billing_type, currency, rate, start_date, status,
                                                version, created_by_user_id, withdrawn_reason, current_version_id)
                        select '%s', o.tenant_id, o.id, o.application_id, o.candidate_id, o.job_id, 'Test Role',
                               'FREELANCER', 'FIXED', 'INR', 1000.00, date '2026-11-01', 'WITHDRAWN', 1, 1,
                               'test fixture', gen_random_uuid()
                        from offers o where o.id = '%s'""".formatted(cardId, offerId));
                insertMirroredVersion(statement, cardId);
                connection.commit();
            } catch (RuntimeException | java.sql.SQLException exception) {
                connection.rollback();
                throw exception;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
            return null;
        });
        return cardId;
    }

    /**
     * Inserts the current version row for a rate_cards row written directly by a
     * test, mirroring its status the way the V12 backfill would. Must run in the
     * same transaction that inserted the card (its current_version_id foreign key
     * is checked at commit).
     */
    public static void insertMirroredVersion(JdbcTemplate jdbcTemplate, UUID rateCardId) {
        jdbcTemplate.execute("set local session_replication_role = replica");
        jdbcTemplate.update(MIRROR_VERSION_SQL, rateCardId);
    }

    private static void insertMirroredVersion(Statement statement, UUID rateCardId) throws java.sql.SQLException {
        statement.execute(MIRROR_VERSION_SQL.replace("?", "'" + rateCardId + "'"));
    }

    private static final String MIRROR_VERSION_SQL = """
                insert into rate_card_versions (
                    id, rate_card_id, tenant_id, version_number, status, created_by_user_id, created_by_name,
                    application_id, candidate_id, job_id, role, project, employment_type, billing_type, currency,
                    rate, start_date, end_date, max_hours, notes, sent_at, accepted_at, consent_statement_version,
                    revision_notes, revision_requested_at, withdrawn_reason, withdrawn_at)
                select rc.current_version_id, rc.id, rc.tenant_id, rc.version, rc.status, rc.created_by_user_id,
                       rc.created_by_name, rc.application_id, rc.candidate_id, rc.job_id, rc.role, rc.project,
                       rc.employment_type, rc.billing_type, rc.currency, rc.rate, rc.start_date, rc.end_date,
                       rc.max_hours, rc.notes,
                       case when rc.status = 'DRAFT' then null else coalesce(rc.sent_at, current_timestamp) end,
                       case when rc.status = 'ACCEPTED' then coalesce(rc.accepted_at, current_timestamp) end,
                       case when rc.status = 'ACCEPTED' then 'LEGACY_UNRECORDED_PRE_V12' end,
                       case when rc.status = 'REVISION_REQUESTED' then coalesce(rc.revision_notes, 'test revision') end,
                       case when rc.status = 'REVISION_REQUESTED' then current_timestamp end,
                       case when rc.status = 'WITHDRAWN' then coalesce(rc.withdrawn_reason, 'test withdrawal') end,
                       case when rc.status = 'WITHDRAWN' then current_timestamp end
                from rate_cards rc where rc.id = ?""";
}
