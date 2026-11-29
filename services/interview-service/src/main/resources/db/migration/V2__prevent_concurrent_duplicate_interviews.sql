-- Migration V2: Prevent concurrent duplicate scheduled interviews.
--
-- Enforces database-level concurrency protection so that no more than one
-- active (SCHEDULED) interview can exist for the same (tenant_id, application_id, round).
--
-- 1. Pre-constraint diagnostic verification:
-- If existing data contains ambiguous active duplicates for the same round stage,
-- fail fast with an explicit diagnostic message detailing the conflicting interviews.
-- Data must not be silently deleted or arbitrarily cancelled without operator review.
DO $$
DECLARE
    ambiguous_dups TEXT;
BEGIN
    SELECT string_agg(
        format('Application: %s, Canonical Round: %s -> Interviews: [%s]',
               application_id, norm_round, interview_list),
        E'\n'
    )
    INTO ambiguous_dups
    FROM (
        SELECT application_id,
               CASE
                   WHEN round ~* '\m(L-?1|ROUND[ _-]?1|LEVEL[ _-]?1)\y' THEN 'L1'
                   WHEN round ~* '\m(L-?2|ROUND[ _-]?2|LEVEL[ _-]?2)\y' THEN 'L2'
                   WHEN round ~* '\mHR\y' THEN 'HR'
                   WHEN round ~* '\mMANAGERIAL\y' THEN 'MANAGERIAL'
                   ELSE lower(trim(round))
               END AS norm_round,
               string_agg(format('id: %s, scheduled_at: %s, mode: %s, subject: "%s"', id, scheduled_at, mode, subject), '; ') AS interview_list
        FROM interviews
        WHERE status = 'SCHEDULED'
        GROUP BY tenant_id, application_id,
                 CASE
                     WHEN round ~* '\m(L-?1|ROUND[ _-]?1|LEVEL[ _-]?1)\y' THEN 'L1'
                     WHEN round ~* '\m(L-?2|ROUND[ _-]?2|LEVEL[ _-]?2)\y' THEN 'L2'
                     WHEN round ~* '\mHR\y' THEN 'HR'
                     WHEN round ~* '\mMANAGERIAL\y' THEN 'MANAGERIAL'
                     ELSE lower(trim(round))
                 END
        HAVING count(*) > 1
    ) sub;

    IF ambiguous_dups IS NOT NULL THEN
        RAISE EXCEPTION E'Flyway migration V2 aborted: Ambiguous active scheduled interviews found:\n%\nPlease review and resolve these records manually before applying the unique index.', ambiguous_dups;
    END IF;
END $$;

-- 2. Partial unique index on active interviews:
-- Includes tenant_id, application_id, and canonicalized round category.
-- Uses word boundaries (\m and \y) to prevent accidental matching of substrings
-- (e.g., 'Thread Analysis' or 'Chronological' matching 'HR', or 'Round 10' matching 'Round 1').
-- Custom rounds normalize to lower(trim(round)).
-- Restricted to active interviews (status = 'SCHEDULED') so that cancelled
-- interviews remain preserved in audit history and rescheduling is permitted.
CREATE UNIQUE INDEX uq_interviews_tenant_app_active_round
    ON interviews (
        tenant_id,
        application_id,
        (
            CASE
                WHEN round ~* '\m(L-?1|ROUND[ _-]?1|LEVEL[ _-]?1)\y' THEN 'L1'
                WHEN round ~* '\m(L-?2|ROUND[ _-]?2|LEVEL[ _-]?2)\y' THEN 'L2'
                WHEN round ~* '\mHR\y' THEN 'HR'
                WHEN round ~* '\mMANAGERIAL\y' THEN 'MANAGERIAL'
                ELSE lower(trim(round))
            END
        )
    )
    WHERE (status = 'SCHEDULED');
