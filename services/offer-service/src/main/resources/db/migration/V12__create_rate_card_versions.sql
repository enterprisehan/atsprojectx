-- ============================================================================
-- V12__create_rate_card_versions.sql
-- Freelancer Recruitment & Rate Card Versioning Architecture
-- Incorporates DEF-32 (legacy SENT activation) and DEF-33 (SENT->ACCEPTED protection)
-- DEF-38: status-scoped historical backfill (all six statuses, incl. SUPERSEDED);
--         timestamps derived from legacy updated_at are flagged in
--         reconstructed_timestamp_columns.
-- DEF-39: full outbox tuple (rate_card_id, card_version, application_id, tenant_id)
--         is resolved against the backfilled current version (rate_cards.version) before
--         any constraint is added. A legacy card's current terms keep their own version
--         number; earlier versions were never stored and are not invented.
-- ============================================================================

-- 0. Required Extensions
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Preflight Validations (Zero Casts, Fully NULL-Aware)
DO $$
DECLARE
    v_missing_tenant_count INTEGER;
    v_invalid_status_count INTEGER;
    v_invalid_employment_count INTEGER;
    v_invalid_billing_count INTEGER;
    v_invalid_currency_count INTEGER;
    v_non_positive_rate_count INTEGER;
    v_invalid_hours_count INTEGER;
    v_invalid_dates_count INTEGER;
    v_missing_role_count INTEGER;
    v_missing_ids_count INTEGER;
    v_missing_start_date_count INTEGER;
    v_missing_accepted_at_count INTEGER;
    v_duplicate_live_card_count INTEGER;
    v_invalid_outbox_uuid_count INTEGER;
    v_invalid_outbox_version_count INTEGER;
    v_missing_parent_card_count INTEGER;
    v_invalid_status_evidence_count INTEGER;
    v_missing_status_evidence_count INTEGER;
    v_outbox_app_mismatch_count INTEGER;
    v_outbox_tenant_mismatch_count INTEGER;
    v_outbox_version_orphan_count INTEGER;
    v_outbox_tuple_unresolved_count INTEGER;
    v_outbox_duplicate_tuple_count INTEGER;
BEGIN
    SELECT COUNT(*) INTO v_missing_tenant_count FROM rate_cards WHERE tenant_id IS NULL OR TRIM(tenant_id) = '';
    -- DEF-38: every status the version table supports is mapped explicitly (exact, case-sensitive);
    -- anything else, including SQL NULL, stops the migration.
    SELECT COUNT(*) INTO v_invalid_status_count FROM rate_cards
    WHERE CASE WHEN status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REVISION_REQUESTED', 'WITHDRAWN', 'SUPERSEDED') THEN FALSE ELSE TRUE END;
    SELECT COUNT(*) INTO v_invalid_employment_count FROM rate_cards WHERE employment_type IS NULL OR employment_type NOT IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'CONSULTANT', 'INTERNSHIP', 'TEMPORARY', 'FREELANCER');
    SELECT COUNT(*) INTO v_invalid_billing_count FROM rate_cards WHERE billing_type IS NULL OR billing_type NOT IN ('HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'FIXED', 'FIXED_PRICE');
    SELECT COUNT(*) INTO v_invalid_currency_count FROM rate_cards WHERE currency IS NULL OR currency !~ '^[A-Z]{3}$';
    SELECT COUNT(*) INTO v_non_positive_rate_count FROM rate_cards WHERE rate IS NULL OR rate <= 0;
    SELECT COUNT(*) INTO v_invalid_hours_count FROM rate_cards WHERE max_hours IS NOT NULL AND max_hours <= 0;
    SELECT COUNT(*) INTO v_invalid_dates_count FROM rate_cards WHERE start_date IS NOT NULL AND end_date IS NOT NULL AND end_date < start_date;
    SELECT COUNT(*) INTO v_missing_role_count FROM rate_cards WHERE role IS NULL OR TRIM(role) = '';
    SELECT COUNT(*) INTO v_missing_ids_count FROM rate_cards WHERE id IS NULL OR application_id IS NULL OR candidate_id IS NULL OR job_id IS NULL OR created_by_user_id IS NULL;
    SELECT COUNT(*) INTO v_missing_start_date_count FROM rate_cards
    WHERE start_date IS NULL
      AND (status IN ('SENT', 'ACCEPTED', 'REVISION_REQUESTED', 'SUPERSEDED')
           OR (status = 'WITHDRAWN' AND sent_at IS NOT NULL));
    SELECT COUNT(*) INTO v_missing_accepted_at_count FROM rate_cards WHERE status = 'ACCEPTED' AND accepted_at IS NULL;

    -- DEF-38: evidence belonging to a lifecycle stage the card never reached is not
    -- silently copied or dropped; the row is reported. (Legacy withdraw() stamps
    -- superseded_at as the withdrawal time, so WITHDRAWN may carry it.)
    SELECT COUNT(*) INTO v_invalid_status_evidence_count FROM rate_cards
    WHERE (status = 'DRAFT' AND (sent_at IS NOT NULL OR accepted_at IS NOT NULL OR revision_notes IS NOT NULL
                                 OR withdrawn_reason IS NOT NULL OR superseded_at IS NOT NULL))
       OR (status = 'SENT' AND (accepted_at IS NOT NULL OR revision_notes IS NOT NULL
                                OR withdrawn_reason IS NOT NULL OR superseded_at IS NOT NULL))
       OR (status = 'REVISION_REQUESTED' AND (accepted_at IS NOT NULL OR withdrawn_reason IS NOT NULL
                                              OR superseded_at IS NOT NULL))
       OR (status = 'ACCEPTED' AND (revision_notes IS NOT NULL OR withdrawn_reason IS NOT NULL
                                    OR superseded_at IS NOT NULL))
       OR (status = 'WITHDRAWN' AND accepted_at IS NOT NULL)
       OR (status = 'SUPERSEDED' AND (accepted_at IS NOT NULL OR withdrawn_reason IS NOT NULL));

    -- DEF-38: evidence a status cannot exist without. A missing send time on a
    -- dispatched card is not rejected: it is reconstructed from updated_at and
    -- flagged in reconstructed_timestamp_columns (see the backfill).
    SELECT COUNT(*) INTO v_missing_status_evidence_count FROM rate_cards
    WHERE (status = 'REVISION_REQUESTED' AND (revision_notes IS NULL OR TRIM(revision_notes) = ''))
       OR (status = 'WITHDRAWN' AND (withdrawn_reason IS NULL OR TRIM(withdrawn_reason) = ''));

    SELECT COUNT(*) INTO v_duplicate_live_card_count FROM (
        SELECT tenant_id, application_id FROM rate_cards
        WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED')
        GROUP BY tenant_id, application_id HAVING COUNT(*) > 1
    ) dup;

    SELECT COUNT(*) INTO v_invalid_outbox_uuid_count FROM offer_outbox
    WHERE event_type IN ('RateCardSent', 'RateCardAccepted')
      AND (payload->>'rateCardId' IS NULL OR payload->>'rateCardId' !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$');

    SELECT COUNT(*) INTO v_invalid_outbox_version_count FROM offer_outbox
    WHERE event_type IN ('RateCardSent', 'RateCardAccepted')
      AND CASE
          WHEN payload->>'cardVersion' IS NULL THEN TRUE
          WHEN TRIM(payload->>'cardVersion') = '' THEN TRUE
          WHEN payload->>'cardVersion' !~ '^[1-9][0-9]*$' THEN TRUE
          WHEN length(payload->>'cardVersion') > 10 THEN TRUE
          WHEN (payload->>'cardVersion')::bigint > 2147483647 THEN TRUE
          ELSE FALSE
      END;

    -- Zero-cast existence check
    SELECT COUNT(*) INTO v_missing_parent_card_count FROM offer_outbox o
    WHERE o.event_type IN ('RateCardSent', 'RateCardAccepted')
      AND (
          o.payload->>'rateCardId' IS NULL
          OR o.payload->>'rateCardId' !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
          OR NOT EXISTS (SELECT 1 FROM rate_cards rc WHERE rc.id::text = lower(o.payload->>'rateCardId'))
      );

    -- DEF-39: the whole tuple must resolve to the row the backfill below creates for the
    -- card's current terms: (rc.id, rc.version, rc.application_id, rc.tenant_id). Zero casts; joins are on
    -- text so malformed values simply fail to match. Where the payload names an
    -- applicationId it must agree as well (a JSON null counts as a mismatch).
    SELECT COUNT(*) INTO v_outbox_app_mismatch_count
    FROM offer_outbox o JOIN rate_cards rc ON rc.id::text = lower(o.payload->>'rateCardId')
    WHERE o.event_type IN ('RateCardSent', 'RateCardAccepted')
      AND (o.application_id IS NULL
           OR rc.application_id IS DISTINCT FROM o.application_id
           OR (o.payload ? 'applicationId'
               AND (o.payload->>'applicationId' IS NULL
                    OR lower(o.payload->>'applicationId') IS DISTINCT FROM rc.application_id::text)));

    SELECT COUNT(*) INTO v_outbox_tenant_mismatch_count
    FROM offer_outbox o JOIN rate_cards rc ON rc.id::text = lower(o.payload->>'rateCardId')
    WHERE o.event_type IN ('RateCardSent', 'RateCardAccepted')
      AND (o.tenant_id IS NULL OR rc.tenant_id IS DISTINCT FROM o.tenant_id);

    -- Well-formed cardVersion naming a version the backfill does not create.
    SELECT COUNT(*) INTO v_outbox_version_orphan_count
    FROM offer_outbox o JOIN rate_cards rc ON rc.id::text = lower(o.payload->>'rateCardId')
    WHERE o.event_type IN ('RateCardSent', 'RateCardAccepted')
      AND o.payload->>'cardVersion' ~ '^[1-9][0-9]*$'
      AND o.payload->>'cardVersion' <> rc.version::text;

    -- Catch-all: NOT EXISTS over plain equality, so a NULL anywhere in the tuple
    -- can only make the row count as unresolved, never let it through.
    SELECT COUNT(*) INTO v_outbox_tuple_unresolved_count FROM offer_outbox o
    WHERE o.event_type IN ('RateCardSent', 'RateCardAccepted')
      AND NOT EXISTS (
          SELECT 1 FROM rate_cards rc
          WHERE rc.id::text = lower(o.payload->>'rateCardId')
            AND o.payload->>'cardVersion' = rc.version::text
            AND rc.application_id = o.application_id
            AND rc.tenant_id = o.tenant_id
            AND (NOT (o.payload ? 'applicationId')
                 OR lower(o.payload->>'applicationId') = rc.application_id::text)
      );

    -- Would violate uq_offer_outbox_rate_card_event_version once columns are filled.
    SELECT COUNT(*) INTO v_outbox_duplicate_tuple_count FROM (
        SELECT 1 FROM offer_outbox
        WHERE event_type IN ('RateCardSent', 'RateCardAccepted')
          AND payload->>'rateCardId' IS NOT NULL AND payload->>'cardVersion' IS NOT NULL
        GROUP BY lower(payload->>'rateCardId'), event_type, payload->>'cardVersion'
        HAVING COUNT(*) > 1
    ) dup;

    IF v_missing_tenant_count > 0 OR v_invalid_status_count > 0 OR v_invalid_employment_count > 0
       OR v_invalid_billing_count > 0 OR v_invalid_currency_count > 0 OR v_non_positive_rate_count > 0
       OR v_invalid_hours_count > 0 OR v_invalid_dates_count > 0 OR v_missing_role_count > 0
       OR v_missing_ids_count > 0 OR v_missing_start_date_count > 0 OR v_missing_accepted_at_count > 0
       OR v_duplicate_live_card_count > 0 OR v_invalid_outbox_uuid_count > 0 OR v_invalid_outbox_version_count > 0
       OR v_missing_parent_card_count > 0
       OR v_invalid_status_evidence_count > 0 OR v_missing_status_evidence_count > 0
       OR v_outbox_app_mismatch_count > 0 OR v_outbox_tenant_mismatch_count > 0
       OR v_outbox_version_orphan_count > 0 OR v_outbox_tuple_unresolved_count > 0
       OR v_outbox_duplicate_tuple_count > 0 THEN
        RAISE EXCEPTION 'V12 Preflight Failed: [blank_tenant=%, invalid_status=%, invalid_emp=%, invalid_billing=%, invalid_curr=%, bad_rate=%, bad_hours=%, bad_dates=%, bad_role=%, bad_ids=%, missing_start_date=%, missing_accepted_at=%, duplicate_live_cards=%, invalid_status_evidence=%, missing_status_evidence=%, outbox_bad_uuid=%, outbox_bad_version=%, outbox_missing_parent=%, outbox_app_mismatch=%, outbox_tenant_mismatch=%, outbox_version_orphan=%, outbox_tuple_unresolved=%, outbox_duplicate_tuple=%]',
            v_missing_tenant_count, v_invalid_status_count, v_invalid_employment_count,
            v_invalid_billing_count, v_invalid_currency_count, v_non_positive_rate_count,
            v_invalid_hours_count, v_invalid_dates_count, v_missing_role_count,
            v_missing_ids_count, v_missing_start_date_count, v_missing_accepted_at_count,
            v_duplicate_live_card_count, v_invalid_status_evidence_count, v_missing_status_evidence_count,
            v_invalid_outbox_uuid_count, v_invalid_outbox_version_count,
            v_missing_parent_card_count, v_outbox_app_mismatch_count, v_outbox_tenant_mismatch_count,
            v_outbox_version_orphan_count, v_outbox_tuple_unresolved_count, v_outbox_duplicate_tuple_count;
    END IF;
END $$;

-- 2. Modify existing rate_cards table
ALTER TABLE rate_cards ALTER COLUMN offer_id DROP NOT NULL;
ALTER TABLE rate_cards DROP CONSTRAINT ck_rate_cards_billing_type;
ALTER TABLE rate_cards ADD CONSTRAINT ck_rate_cards_billing_type
    CHECK (billing_type IN ('HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'FIXED', 'FIXED_PRICE'));

-- 3. Create rate_card_versions table (44 columns)
CREATE TABLE rate_card_versions (
    id UUID PRIMARY KEY,
    rate_card_id UUID NOT NULL REFERENCES rate_cards (id) ON DELETE CASCADE,
    tenant_id VARCHAR(100) NOT NULL,
    version_number INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,

    created_by_user_id INTEGER NOT NULL,
    created_by_name VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    application_id UUID NOT NULL,
    candidate_id INTEGER NOT NULL,
    job_id UUID NOT NULL,

    role VARCHAR(150) NOT NULL,
    project VARCHAR(150),
    employment_type VARCHAR(20) NOT NULL,
    billing_type VARCHAR(20) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    rate NUMERIC(12, 2) NOT NULL,
    start_date DATE,
    end_date DATE,
    max_hours INTEGER,
    notes VARCHAR(4000),

    commercial_terms_digest VARCHAR(64),

    sent_at TIMESTAMPTZ,
    public_token_jti VARCHAR(255),
    public_token_expires_at TIMESTAMPTZ,

    accepted_at TIMESTAMPTZ,
    candidate_signature_name VARCHAR(255),
    candidate_ip VARCHAR(45),
    candidate_user_agent VARCHAR(1000),
    consent_statement_version VARCHAR(50),
    consent_statement_text TEXT,
    consent_statement_digest VARCHAR(64),

    revision_notes VARCHAR(2000),
    revision_requested_at TIMESTAMPTZ,
    revision_requested_by_user_id INTEGER,
    revision_requested_by_name VARCHAR(255),

    withdrawn_reason VARCHAR(2000),
    withdrawn_at TIMESTAMPTZ,
    withdrawn_by_user_id INTEGER,
    withdrawn_by_name VARCHAR(255),

    superseded_at TIMESTAMPTZ,
    superseded_by_version_id UUID REFERENCES rate_card_versions (id),

    -- DEF-38: names the lifecycle timestamp columns of a backfilled row whose value
    -- was reconstructed from legacy rate_cards.updated_at rather than recorded at
    -- the event. NULL = every timestamp on the row is genuine. Set only by the
    -- backfill; inserts may not set it and updates may not change it.
    reconstructed_timestamp_columns TEXT[],

    CONSTRAINT uq_rcv_card_version UNIQUE (rate_card_id, version_number),
    CONSTRAINT uq_rcv_id_card_tenant UNIQUE (id, rate_card_id, tenant_id),
    CONSTRAINT uq_rcv_card_version_app_tenant UNIQUE (rate_card_id, version_number, application_id, tenant_id),

    CONSTRAINT ck_rcv_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_rcv_version_positive CHECK (version_number >= 1),
    CONSTRAINT ck_rcv_status CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REVISION_REQUESTED', 'SUPERSEDED', 'WITHDRAWN')),
    CONSTRAINT ck_rcv_employment_type CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'CONSULTANT', 'INTERNSHIP', 'TEMPORARY', 'FREELANCER')),
    CONSTRAINT ck_rcv_billing_type CHECK (billing_type IN ('HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'FIXED', 'FIXED_PRICE')),
    CONSTRAINT ck_rcv_currency_iso CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_rcv_rate_positive CHECK (rate > 0),
    CONSTRAINT ck_rcv_max_hours_positive CHECK (max_hours IS NULL OR max_hours > 0),
    CONSTRAINT ck_rcv_dates CHECK (end_date IS NULL OR start_date IS NULL OR end_date >= start_date),
    -- A card withdrawn before it was ever dispatched may still lack a start date.
    CONSTRAINT ck_rcv_start_date_required CHECK (
        status = 'DRAFT' OR (status = 'WITHDRAWN' AND sent_at IS NULL) OR start_date IS NOT NULL),
    CONSTRAINT ck_rcv_reconstructed_timestamps CHECK (
        reconstructed_timestamp_columns IS NULL
        OR (cardinality(reconstructed_timestamp_columns) >= 1
            AND array_position(reconstructed_timestamp_columns, NULL) IS NULL
            AND reconstructed_timestamp_columns
                <@ ARRAY['sent_at', 'revision_requested_at', 'withdrawn_at', 'superseded_at']::text[]
            AND ('sent_at' <> ALL (reconstructed_timestamp_columns) OR sent_at IS NOT NULL)
            AND ('revision_requested_at' <> ALL (reconstructed_timestamp_columns) OR revision_requested_at IS NOT NULL)
            AND ('withdrawn_at' <> ALL (reconstructed_timestamp_columns) OR withdrawn_at IS NOT NULL)
            AND ('superseded_at' <> ALL (reconstructed_timestamp_columns) OR superseded_at IS NOT NULL))
    ),

    CONSTRAINT ck_rcv_accepted_evidence CHECK (
        CASE
            WHEN status <> 'ACCEPTED' THEN TRUE
            WHEN consent_statement_version = 'LEGACY_UNRECORDED_PRE_V12' THEN (
                accepted_at IS NOT NULL
                AND candidate_signature_name IS NULL
                AND candidate_ip IS NULL
                AND candidate_user_agent IS NULL
                AND consent_statement_text IS NULL
                AND consent_statement_digest IS NULL
            )
            WHEN consent_statement_version IS NOT NULL
                 AND TRIM(consent_statement_version) <> ''
                 AND consent_statement_version <> 'LEGACY_UNRECORDED_PRE_V12' THEN (
                accepted_at IS NOT NULL
                AND candidate_signature_name IS NOT NULL AND TRIM(candidate_signature_name) <> ''
                AND candidate_ip IS NOT NULL AND TRIM(candidate_ip) <> ''
                AND candidate_user_agent IS NOT NULL AND TRIM(candidate_user_agent) <> ''
                AND consent_statement_text IS NOT NULL AND TRIM(consent_statement_text) <> ''
                AND consent_statement_digest IS NOT NULL AND consent_statement_digest ~ '^[0-9a-f]{64}$'
            )
            ELSE FALSE
        END
    ),
    CONSTRAINT ck_rcv_non_accepted_evidence CHECK (
        CASE
            WHEN status = 'ACCEPTED' THEN TRUE
            ELSE (
                accepted_at IS NULL
                AND candidate_signature_name IS NULL
                AND candidate_ip IS NULL
                AND candidate_user_agent IS NULL
                AND consent_statement_version IS NULL
                AND consent_statement_text IS NULL
                AND consent_statement_digest IS NULL
            )
        END
    )
);

CREATE INDEX ix_rcv_card_created ON rate_card_versions (rate_card_id, created_at);
CREATE INDEX ix_rcv_tenant_app ON rate_card_versions (tenant_id, application_id);
CREATE INDEX ix_rcv_token_jti ON rate_card_versions (public_token_jti) WHERE public_token_jti IS NOT NULL;

-- 4. Backfill each existing card's current terms as version rc.version (BEFORE triggers attached).
--    Only the current terms survive in legacy rate_cards, so a card at version 3 gets one row, v3.
-- DEF-38 status-scoped mapping (preflight has already rejected anything else):
--   DRAFT               no lifecycle evidence
--   SENT                sent_at
--                       (SENT, REVISION_REQUESTED, ACCEPTED, SUPERSEDED: a NULL legacy sent_at
--                        becomes updated_at, flagged 'sent_at' (reconstructed))
--   REVISION_REQUESTED  sent_at, revision_notes; revision_requested_at := updated_at (reconstructed)
--   ACCEPTED            sent_at, accepted_at, consent marker LEGACY_UNRECORDED_PRE_V12
--   WITHDRAWN           sent_at (if dispatched), revision_notes (if any), withdrawn_reason;
--                       withdrawn_at := superseded_at (legacy withdraw() stamp, genuine)
--                                       else updated_at (reconstructed); superseded_at := NULL
--   SUPERSEDED          sent_at, revision_notes (if any);
--                       superseded_at := superseded_at (genuine) else updated_at (reconstructed);
--                       superseded_by_version_id stays NULL (no successor row is reconstructable)
-- updated_at is the legacy row's own last-modified time, copied verbatim.
INSERT INTO rate_card_versions (
    id, rate_card_id, tenant_id, version_number, status,
    created_by_user_id, created_by_name, created_at, updated_at,
    application_id, candidate_id, job_id,
    role, project, employment_type, billing_type, currency, rate,
    start_date, end_date, max_hours, notes, commercial_terms_digest,
    sent_at, public_token_jti, public_token_expires_at,
    accepted_at, candidate_signature_name, candidate_ip, candidate_user_agent,
    consent_statement_version, consent_statement_text, consent_statement_digest,
    revision_notes, revision_requested_at, revision_requested_by_user_id, revision_requested_by_name,
    withdrawn_reason, withdrawn_at, withdrawn_by_user_id, withdrawn_by_name,
    superseded_at, superseded_by_version_id,
    reconstructed_timestamp_columns
)
SELECT
    gen_random_uuid(), rc.id, rc.tenant_id, rc.version, rc.status,
    rc.created_by_user_id, rc.created_by_name, rc.created_at, rc.updated_at,
    rc.application_id, rc.candidate_id, rc.job_id,
    rc.role, rc.project, rc.employment_type, rc.billing_type, rc.currency, rc.rate,
    rc.start_date, rc.end_date, rc.max_hours, rc.notes, NULL,
    CASE
        WHEN rc.status = 'DRAFT' THEN NULL
        WHEN rc.status IN ('SENT', 'REVISION_REQUESTED', 'ACCEPTED', 'SUPERSEDED')
            THEN COALESCE(rc.sent_at, rc.updated_at)
        ELSE rc.sent_at
    END, NULL, NULL,
    CASE WHEN rc.status = 'ACCEPTED' THEN rc.accepted_at ELSE NULL END, NULL, NULL, NULL,
    CASE WHEN rc.status = 'ACCEPTED' THEN 'LEGACY_UNRECORDED_PRE_V12' ELSE NULL END,
    NULL, NULL,
    CASE WHEN rc.status IN ('REVISION_REQUESTED', 'WITHDRAWN', 'SUPERSEDED') THEN rc.revision_notes ELSE NULL END,
    CASE WHEN rc.status = 'REVISION_REQUESTED' THEN rc.updated_at ELSE NULL END, NULL, NULL,
    CASE WHEN rc.status = 'WITHDRAWN' THEN rc.withdrawn_reason ELSE NULL END,
    CASE WHEN rc.status = 'WITHDRAWN' THEN COALESCE(rc.superseded_at, rc.updated_at) ELSE NULL END, NULL, NULL,
    CASE WHEN rc.status = 'SUPERSEDED' THEN COALESCE(rc.superseded_at, rc.updated_at) ELSE NULL END, NULL,
    NULLIF(array_remove(ARRAY[
        CASE WHEN rc.status IN ('SENT', 'REVISION_REQUESTED', 'ACCEPTED', 'SUPERSEDED') AND rc.sent_at IS NULL
             THEN 'sent_at' END,
        CASE WHEN rc.status = 'REVISION_REQUESTED' THEN 'revision_requested_at' END,
        CASE WHEN rc.status = 'WITHDRAWN' AND rc.superseded_at IS NULL THEN 'withdrawn_at' END,
        CASE WHEN rc.status = 'SUPERSEDED' AND rc.superseded_at IS NULL THEN 'superseded_at' END
    ]::text[], NULL), '{}'::text[])
FROM rate_cards rc;

-- 5. Add current_version_id and composite foreign key to rate_cards
ALTER TABLE rate_cards ADD COLUMN current_version_id UUID;

UPDATE rate_cards rc
SET current_version_id = rcv.id
FROM rate_card_versions rcv
WHERE rcv.rate_card_id = rc.id; -- exactly one backfilled row per card

ALTER TABLE rate_cards ALTER COLUMN current_version_id SET NOT NULL;
ALTER TABLE rate_cards ADD CONSTRAINT fk_rate_cards_current_version_composite
    FOREIGN KEY (current_version_id, id, tenant_id)
    REFERENCES rate_card_versions (id, rate_card_id, tenant_id)
    -- rate_cards and rate_card_versions reference each other: a new card and its
    -- first version are inserted in one transaction, so this side is checked at commit.
    DEFERRABLE INITIALLY DEFERRED;

-- 6. Canonical Terms JSON Serialization Function
CREATE OR REPLACE FUNCTION rcv_canonical_commercial_terms_json(
    p_application_id UUID, p_billing_type VARCHAR, p_currency VARCHAR,
    p_employment_type VARCHAR, p_end_date DATE, p_max_hours INTEGER,
    p_notes VARCHAR, p_rate NUMERIC, p_rate_card_id UUID,
    p_role VARCHAR, p_start_date DATE, p_version_number INTEGER
) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
    RETURN '{'
        || '"applicationId":' || to_json(lower(p_application_id::text)) || ','
        || '"billingType":' || to_json(p_billing_type::text) || ','
        || '"currency":' || to_json(p_currency::text) || ','
        || '"employmentType":' || to_json(p_employment_type::text) || ','
        || '"endDate":' || CASE WHEN p_end_date IS NULL THEN 'null' ELSE to_json(to_char(p_end_date, 'YYYY-MM-DD')) END || ','
        || '"maxHours":' || CASE WHEN p_max_hours IS NULL THEN 'null' ELSE p_max_hours::text END || ','
        || '"notes":' || CASE WHEN p_notes IS NULL THEN 'null' ELSE to_json(p_notes::text) END || ','
        || '"rate":' || to_json(to_char(p_rate, 'FM999999999990.00')) || ','
        || '"rateCardId":' || to_json(lower(p_rate_card_id::text)) || ','
        || '"role":' || to_json(p_role::text) || ','
        || '"startDate":' || CASE WHEN p_start_date IS NULL THEN 'null' ELSE to_json(to_char(p_start_date, 'YYYY-MM-DD')) END || ','
        || '"versionNumber":' || p_version_number::text
        || '}';
END;
$$;

-- 7. Trigger Functions (incorporating DEF-32 and DEF-33)
CREATE OR REPLACE FUNCTION trg_rate_card_versions_protect()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_canonical_json TEXT;
    v_computed_digest VARCHAR(64);
    v_consent_digest VARCHAR(64);
BEGIN
    IF OLD.status IN ('ACCEPTED', 'SUPERSEDED', 'WITHDRAWN') THEN
        RAISE EXCEPTION 'RCV_ERR_TERMINAL_IMMUTABLE: Records in status % cannot be modified.', OLD.status;
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.rate_card_id IS DISTINCT FROM OLD.rate_card_id
       OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id
       OR NEW.version_number IS DISTINCT FROM OLD.version_number
       OR NEW.application_id IS DISTINCT FROM OLD.application_id
       OR NEW.candidate_id IS DISTINCT FROM OLD.candidate_id
       OR NEW.job_id IS DISTINCT FROM OLD.job_id
       OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
       OR NEW.created_by_name IS DISTINCT FROM OLD.created_by_name
       OR NEW.created_at IS DISTINCT FROM OLD.created_at
       OR NEW.reconstructed_timestamp_columns IS DISTINCT FROM OLD.reconstructed_timestamp_columns THEN
        RAISE EXCEPTION 'RCV_ERR_IDENTITY_IMMUTABLE: Primary identity and audit fields cannot be changed.';
    END IF;

    -- 1. DRAFT -> DRAFT (Draft Terms Editing)
    IF OLD.status = 'DRAFT' AND NEW.status = 'DRAFT' THEN
        -- Prohibit any lifecycle evidence or digest from being attached to DRAFT
        IF NEW.commercial_terms_digest IS NOT NULL
           OR NEW.sent_at IS NOT NULL
           OR NEW.public_token_jti IS NOT NULL
           OR NEW.public_token_expires_at IS NOT NULL
           OR NEW.accepted_at IS NOT NULL
           OR NEW.candidate_signature_name IS NOT NULL
           OR NEW.candidate_ip IS NOT NULL
           OR NEW.candidate_user_agent IS NOT NULL
           OR NEW.consent_statement_version IS NOT NULL
           OR NEW.consent_statement_text IS NOT NULL
           OR NEW.consent_statement_digest IS NOT NULL
           OR NEW.revision_notes IS NOT NULL
           OR NEW.revision_requested_at IS NOT NULL
           OR NEW.revision_requested_by_user_id IS NOT NULL
           OR NEW.revision_requested_by_name IS NOT NULL
           OR NEW.withdrawn_reason IS NOT NULL
           OR NEW.withdrawn_at IS NOT NULL
           OR NEW.withdrawn_by_user_id IS NOT NULL
           OR NEW.withdrawn_by_name IS NOT NULL
           OR NEW.superseded_at IS NOT NULL
           OR NEW.superseded_by_version_id IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_DRAFT_EVIDENCE_PROHIBITED: Lifecycle evidence and commercial digest cannot be set on DRAFT records.';
        END IF;

        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    -- 2. DRAFT -> SENT (Dispatch)
    IF OLD.status = 'DRAFT' AND NEW.status = 'SENT' THEN
        -- Commercial terms MUST NOT be mutated during dispatch transition
        IF NEW.role IS DISTINCT FROM OLD.role
           OR NEW.project IS DISTINCT FROM OLD.project
           OR NEW.employment_type IS DISTINCT FROM OLD.employment_type
           OR NEW.billing_type IS DISTINCT FROM OLD.billing_type
           OR NEW.currency IS DISTINCT FROM OLD.currency
           OR NEW.rate IS DISTINCT FROM OLD.rate
           OR NEW.start_date IS DISTINCT FROM OLD.start_date
           OR NEW.end_date IS DISTINCT FROM OLD.end_date
           OR NEW.max_hours IS DISTINCT FROM OLD.max_hours
           OR NEW.notes IS DISTINCT FROM OLD.notes THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_TERMS_MUTATED: Commercial terms cannot be modified during dispatch.';
        END IF;

        -- Prohibit unrelated subsequent lifecycle evidence (acceptance, revision, withdrawal, supersede)
        IF NEW.accepted_at IS NOT NULL
           OR NEW.candidate_signature_name IS NOT NULL
           OR NEW.candidate_ip IS NOT NULL
           OR NEW.candidate_user_agent IS NOT NULL
           OR NEW.consent_statement_version IS NOT NULL
           OR NEW.consent_statement_text IS NOT NULL
           OR NEW.consent_statement_digest IS NOT NULL
           OR NEW.revision_notes IS NOT NULL
           OR NEW.revision_requested_at IS NOT NULL
           OR NEW.revision_requested_by_user_id IS NOT NULL
           OR NEW.revision_requested_by_name IS NOT NULL
           OR NEW.withdrawn_reason IS NOT NULL
           OR NEW.withdrawn_at IS NOT NULL
           OR NEW.withdrawn_by_user_id IS NOT NULL
           OR NEW.withdrawn_by_name IS NOT NULL
           OR NEW.superseded_at IS NOT NULL
           OR NEW.superseded_by_version_id IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_INVALID_EVIDENCE: Unrelated lifecycle evidence cannot be added during dispatch.';
        END IF;

        NEW.sent_at := CURRENT_TIMESTAMP;
        IF NEW.public_token_jti IS NULL OR TRIM(NEW.public_token_jti) = '' THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_NO_TOKEN: Dispatch requires non-blank public_token_jti.';
        END IF;
        IF NEW.public_token_expires_at IS NULL OR NEW.public_token_expires_at <= CURRENT_TIMESTAMP THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_EXPIRY: Dispatch requires future public_token_expires_at.';
        END IF;
        IF NEW.start_date IS NULL THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_NO_START_DATE: Dispatch requires start_date.';
        END IF;

        v_canonical_json := rcv_canonical_commercial_terms_json(
            OLD.application_id, OLD.billing_type, OLD.currency, OLD.employment_type,
            OLD.end_date, OLD.max_hours, OLD.notes, OLD.rate, OLD.rate_card_id,
            OLD.role, OLD.start_date, OLD.version_number
        );
        v_computed_digest := encode(digest(convert_to(v_canonical_json, 'UTF8'), 'sha256'), 'hex');

        IF NEW.commercial_terms_digest IS NOT NULL AND NEW.commercial_terms_digest <> v_computed_digest THEN
            RAISE EXCEPTION 'RCV_ERR_TERMS_DIGEST_MISMATCH: commercial_terms_digest does not match PostgreSQL hash.';
        END IF;

        NEW.commercial_terms_digest := v_computed_digest;
        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    -- SENT -> SENT (DEF-32: Legacy SENT Activation vs Standard Resend)
    IF OLD.status = 'SENT' AND NEW.status = 'SENT' THEN
        -- Unconditionally verify immutability of protected columns
        IF NEW.id IS DISTINCT FROM OLD.id OR NEW.rate_card_id IS DISTINCT FROM OLD.rate_card_id
           OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id OR NEW.version_number IS DISTINCT FROM OLD.version_number
           OR NEW.status IS DISTINCT FROM OLD.status OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
           OR NEW.created_by_name IS DISTINCT FROM OLD.created_by_name OR NEW.created_at IS DISTINCT FROM OLD.created_at
           OR NEW.sent_at IS DISTINCT FROM OLD.sent_at OR NEW.accepted_at IS DISTINCT FROM OLD.accepted_at
           OR NEW.candidate_signature_name IS DISTINCT FROM OLD.candidate_signature_name
           OR NEW.candidate_ip IS DISTINCT FROM OLD.candidate_ip OR NEW.candidate_user_agent IS DISTINCT FROM OLD.candidate_user_agent
           OR NEW.consent_statement_version IS DISTINCT FROM OLD.consent_statement_version
           OR NEW.consent_statement_text IS DISTINCT FROM OLD.consent_statement_text
           OR NEW.consent_statement_digest IS DISTINCT FROM OLD.consent_statement_digest
           OR NEW.revision_notes IS DISTINCT FROM OLD.revision_notes
           OR NEW.revision_requested_at IS DISTINCT FROM OLD.revision_requested_at
           OR NEW.revision_requested_by_user_id IS DISTINCT FROM OLD.revision_requested_by_user_id
           OR NEW.revision_requested_by_name IS DISTINCT FROM OLD.revision_requested_by_name
           OR NEW.withdrawn_reason IS DISTINCT FROM OLD.withdrawn_reason OR NEW.withdrawn_at IS DISTINCT FROM OLD.withdrawn_at
           OR NEW.withdrawn_by_user_id IS DISTINCT FROM OLD.withdrawn_by_user_id OR NEW.withdrawn_by_name IS DISTINCT FROM OLD.withdrawn_by_name
           OR NEW.superseded_at IS DISTINCT FROM OLD.superseded_at OR NEW.superseded_by_version_id IS DISTINCT FROM OLD.superseded_by_version_id
           OR NEW.project IS DISTINCT FROM OLD.project THEN
            RAISE EXCEPTION 'RCV_ERR_SENT_IMMUTABLE: Protected fields cannot be modified while in SENT status.';
        END IF;

        -- CASE A: DEF-32 Narrowly Defined Legacy SENT Activation
        IF OLD.commercial_terms_digest IS NULL AND OLD.public_token_jti IS NULL AND OLD.public_token_expires_at IS NULL THEN
            IF NEW.public_token_jti IS NULL OR TRIM(NEW.public_token_jti) = '' THEN
                RAISE EXCEPTION 'RCV_ERR_LEGACY_SEND_BLANK_JTI: Legacy activation requires non-blank public_token_jti.';
            END IF;
            IF NEW.public_token_expires_at IS NULL OR NEW.public_token_expires_at <= CURRENT_TIMESTAMP THEN
                RAISE EXCEPTION 'RCV_ERR_LEGACY_SEND_EXPIRY: Legacy activation requires future public_token_expires_at.';
            END IF;

            -- Compare all 12 canonical commercial-term inputs between OLD and NEW using IS DISTINCT FROM
            IF NEW.application_id IS DISTINCT FROM OLD.application_id
               OR NEW.billing_type IS DISTINCT FROM OLD.billing_type
               OR NEW.currency IS DISTINCT FROM OLD.currency
               OR NEW.employment_type IS DISTINCT FROM OLD.employment_type
               OR NEW.end_date IS DISTINCT FROM OLD.end_date
               OR NEW.max_hours IS DISTINCT FROM OLD.max_hours
               OR NEW.notes IS DISTINCT FROM OLD.notes
               OR NEW.rate IS DISTINCT FROM OLD.rate
               OR NEW.rate_card_id IS DISTINCT FROM OLD.rate_card_id
               OR NEW.role IS DISTINCT FROM OLD.role
               OR NEW.start_date IS DISTINCT FROM OLD.start_date
               OR NEW.version_number IS DISTINCT FROM OLD.version_number THEN
                RAISE EXCEPTION 'RCV_ERR_LEGACY_ACTIVATE_TERMS_MUTATION: Commercial terms cannot be modified during legacy activation.';
            END IF;

            -- Compute digest strictly from OLD terms, not modified NEW terms
            v_canonical_json := rcv_canonical_commercial_terms_json(
                OLD.application_id, OLD.billing_type, OLD.currency, OLD.employment_type,
                OLD.end_date, OLD.max_hours, OLD.notes, OLD.rate, OLD.rate_card_id,
                OLD.role, OLD.start_date, OLD.version_number
            );
            v_computed_digest := encode(digest(convert_to(v_canonical_json, 'UTF8'), 'sha256'), 'hex');

            -- Reject arbitrary digest injection
            IF NEW.commercial_terms_digest IS NOT NULL AND NEW.commercial_terms_digest <> v_computed_digest THEN
                RAISE EXCEPTION 'RCV_ERR_LEGACY_DIGEST_MISMATCH: Injected commercial terms digest does not match OLD terms hash.';
            END IF;
            NEW.commercial_terms_digest := v_computed_digest;

            NEW.updated_at := CURRENT_TIMESTAMP;
            RETURN NEW;

        -- CASE B: Standard Resend (digest is already set and immutable)
        ELSE
            IF NEW.commercial_terms_digest IS DISTINCT FROM OLD.commercial_terms_digest THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_DIGEST_MUTATION: commercial_terms_digest cannot be modified during standard resend.';
            END IF;

            IF NEW.application_id IS DISTINCT FROM OLD.application_id
               OR NEW.billing_type IS DISTINCT FROM OLD.billing_type
               OR NEW.currency IS DISTINCT FROM OLD.currency
               OR NEW.employment_type IS DISTINCT FROM OLD.employment_type
               OR NEW.end_date IS DISTINCT FROM OLD.end_date
               OR NEW.max_hours IS DISTINCT FROM OLD.max_hours
               OR NEW.notes IS DISTINCT FROM OLD.notes
               OR NEW.rate IS DISTINCT FROM OLD.rate
               OR NEW.rate_card_id IS DISTINCT FROM OLD.rate_card_id
               OR NEW.role IS DISTINCT FROM OLD.role
               OR NEW.start_date IS DISTINCT FROM OLD.start_date
               OR NEW.version_number IS DISTINCT FROM OLD.version_number THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_TERMS_MUTATION: Commercial terms cannot be modified during standard resend.';
            END IF;

            IF NEW.public_token_jti IS NULL OR TRIM(NEW.public_token_jti) = '' THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_BLANK_JTI: Resend requires a non-blank public_token_jti.';
            END IF;
            IF NEW.public_token_jti IS NOT DISTINCT FROM OLD.public_token_jti THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_SAME_JTI: Resend requires a fresh public_token_jti.';
            END IF;
            IF OLD.public_token_expires_at IS NULL THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_OLD_EXPIRY_NULL: Cannot resend when current expiry is NULL.';
            END IF;
            IF NEW.public_token_expires_at IS NULL THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_NEW_EXPIRY_NULL: Resend requires non-null public_token_expires_at.';
            END IF;
            IF NEW.public_token_expires_at <= CURRENT_TIMESTAMP THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_EXPIRY_PAST: Resend expiry must be strictly in the future.';
            END IF;
            IF NEW.public_token_expires_at <= OLD.public_token_expires_at THEN
                RAISE EXCEPTION 'RCV_ERR_RESEND_EXPIRY_NOT_EXTENDED: Resend expiry must be strictly after previous expiry.';
            END IF;

            NEW.updated_at := CURRENT_TIMESTAMP;
            RETURN NEW;
        END IF;
    END IF;

    -- SENT -> ACCEPTED (DEF-33: Complete Commercial Terms & Dispatch Protection)
    IF OLD.status = 'SENT' AND NEW.status = 'ACCEPTED' THEN
        -- Compare all 12 canonical commercial-term inputs between OLD and NEW using IS DISTINCT FROM
        IF NEW.application_id IS DISTINCT FROM OLD.application_id
           OR NEW.billing_type IS DISTINCT FROM OLD.billing_type
           OR NEW.currency IS DISTINCT FROM OLD.currency
           OR NEW.employment_type IS DISTINCT FROM OLD.employment_type
           OR NEW.end_date IS DISTINCT FROM OLD.end_date
           OR NEW.max_hours IS DISTINCT FROM OLD.max_hours
           OR NEW.notes IS DISTINCT FROM OLD.notes
           OR NEW.rate IS DISTINCT FROM OLD.rate
           OR NEW.rate_card_id IS DISTINCT FROM OLD.rate_card_id
           OR NEW.role IS DISTINCT FROM OLD.role
           OR NEW.start_date IS DISTINCT FROM OLD.start_date
           OR NEW.version_number IS DISTINCT FROM OLD.version_number THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_TERMS_MUTATED: Commercial terms cannot be modified during candidate acceptance.';
        END IF;

        IF NEW.commercial_terms_digest IS DISTINCT FROM OLD.commercial_terms_digest THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_DIGEST_MUTATED: commercial_terms_digest cannot be modified during candidate acceptance.';
        END IF;

        IF NEW.id IS DISTINCT FROM OLD.id
           OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id
           OR NEW.candidate_id IS DISTINCT FROM OLD.candidate_id
           OR NEW.job_id IS DISTINCT FROM OLD.job_id
           OR NEW.created_by_user_id IS DISTINCT FROM OLD.created_by_user_id
           OR NEW.created_by_name IS DISTINCT FROM OLD.created_by_name
           OR NEW.created_at IS DISTINCT FROM OLD.created_at
           OR NEW.project IS DISTINCT FROM OLD.project THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_IDENTITY_MUTATED: Identity and audit fields cannot be modified during acceptance.';
        END IF;

        -- Protect token and dispatch evidence from unrelated modification
        IF NEW.sent_at IS DISTINCT FROM OLD.sent_at
           OR NEW.public_token_jti IS DISTINCT FROM OLD.public_token_jti
           OR NEW.public_token_expires_at IS DISTINCT FROM OLD.public_token_expires_at THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_DISPATCH_MUTATED: Dispatch and token evidence cannot be modified during acceptance.';
        END IF;

        -- Prohibit revision, withdrawal, and supersession evidence during acceptance
        IF NEW.revision_notes IS NOT NULL
           OR NEW.revision_requested_at IS NOT NULL
           OR NEW.revision_requested_by_user_id IS NOT NULL
           OR NEW.revision_requested_by_name IS NOT NULL
           OR NEW.withdrawn_reason IS NOT NULL
           OR NEW.withdrawn_at IS NOT NULL
           OR NEW.withdrawn_by_user_id IS NOT NULL
           OR NEW.withdrawn_by_name IS NOT NULL
           OR NEW.superseded_at IS NOT NULL
           OR NEW.superseded_by_version_id IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_INVALID_EVIDENCE: Unrelated lifecycle evidence cannot be added during acceptance.';
        END IF;

        -- Validate legitimate acceptance evidence updates
        -- Unconditionally assign acceptance timestamp (caller-provided values are discarded)
        NEW.accepted_at := CURRENT_TIMESTAMP;
        IF NEW.candidate_signature_name IS NULL OR TRIM(NEW.candidate_signature_name) = '' THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_NO_SIGNATURE: Candidate signature name required.';
        END IF;
        IF NEW.candidate_ip IS NULL OR TRIM(NEW.candidate_ip) = ''
           OR NEW.candidate_user_agent IS NULL OR TRIM(NEW.candidate_user_agent) = '' THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_NO_TELEMETRY: Candidate IP and User Agent required.';
        END IF;
        IF NEW.consent_statement_version IS NULL OR TRIM(NEW.consent_statement_version) = ''
           OR NEW.consent_statement_text IS NULL OR TRIM(NEW.consent_statement_text) = '' THEN
            RAISE EXCEPTION 'RCV_ERR_ACCEPT_NO_CONSENT: Consent text and version required.';
        END IF;

        v_consent_digest := encode(digest(convert_to(NEW.consent_statement_text, 'UTF8'), 'sha256'), 'hex');
        IF NEW.consent_statement_digest IS NULL OR NEW.consent_statement_digest <> v_consent_digest THEN
            RAISE EXCEPTION 'RCV_ERR_CONSENT_DIGEST_MISMATCH: Consent digest does not match text.';
        END IF;

        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    -- 5. SENT -> REVISION_REQUESTED
    IF OLD.status = 'SENT' AND NEW.status = 'REVISION_REQUESTED' THEN
        -- Commercial terms MUST NOT be mutated during revision request
        IF NEW.role IS DISTINCT FROM OLD.role
           OR NEW.project IS DISTINCT FROM OLD.project
           OR NEW.employment_type IS DISTINCT FROM OLD.employment_type
           OR NEW.billing_type IS DISTINCT FROM OLD.billing_type
           OR NEW.currency IS DISTINCT FROM OLD.currency
           OR NEW.rate IS DISTINCT FROM OLD.rate
           OR NEW.start_date IS DISTINCT FROM OLD.start_date
           OR NEW.end_date IS DISTINCT FROM OLD.end_date
           OR NEW.max_hours IS DISTINCT FROM OLD.max_hours
           OR NEW.notes IS DISTINCT FROM OLD.notes
           OR NEW.commercial_terms_digest IS DISTINCT FROM OLD.commercial_terms_digest THEN
            RAISE EXCEPTION 'RCV_ERR_REVISION_TERMS_MUTATED: Commercial terms cannot be modified during revision request.';
        END IF;

        -- Dispatch evidence MUST NOT be mutated
        IF NEW.sent_at IS DISTINCT FROM OLD.sent_at
           OR NEW.public_token_jti IS DISTINCT FROM OLD.public_token_jti
           OR NEW.public_token_expires_at IS DISTINCT FROM OLD.public_token_expires_at THEN
            RAISE EXCEPTION 'RCV_ERR_REVISION_DISPATCH_MUTATED: Dispatch and token evidence cannot be modified during revision request.';
        END IF;

        -- Unrelated lifecycle evidence (acceptance, withdrawal, supersede) prohibited
        IF NEW.accepted_at IS NOT NULL
           OR NEW.candidate_signature_name IS NOT NULL
           OR NEW.candidate_ip IS NOT NULL
           OR NEW.candidate_user_agent IS NOT NULL
           OR NEW.consent_statement_version IS NOT NULL
           OR NEW.consent_statement_text IS NOT NULL
           OR NEW.consent_statement_digest IS NOT NULL
           OR NEW.withdrawn_reason IS NOT NULL
           OR NEW.withdrawn_at IS NOT NULL
           OR NEW.withdrawn_by_user_id IS NOT NULL
           OR NEW.withdrawn_by_name IS NOT NULL
           OR NEW.superseded_at IS NOT NULL
           OR NEW.superseded_by_version_id IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_REVISION_INVALID_EVIDENCE: Unrelated lifecycle evidence cannot be added during revision request.';
        END IF;

        IF NEW.revision_notes IS NULL OR TRIM(NEW.revision_notes) = '' THEN
            RAISE EXCEPTION 'RCV_ERR_REVISION_NO_NOTES: Revision notes required.';
        END IF;
        NEW.revision_requested_at := CURRENT_TIMESTAMP;

        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    -- 6, 7, 8. (DRAFT|SENT|REVISION_REQUESTED) -> WITHDRAWN
    IF OLD.status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED') AND NEW.status = 'WITHDRAWN' THEN
        -- Commercial terms MUST NOT be mutated during withdrawal
        IF NEW.role IS DISTINCT FROM OLD.role
           OR NEW.project IS DISTINCT FROM OLD.project
           OR NEW.employment_type IS DISTINCT FROM OLD.employment_type
           OR NEW.billing_type IS DISTINCT FROM OLD.billing_type
           OR NEW.currency IS DISTINCT FROM OLD.currency
           OR NEW.rate IS DISTINCT FROM OLD.rate
           OR NEW.start_date IS DISTINCT FROM OLD.start_date
           OR NEW.end_date IS DISTINCT FROM OLD.end_date
           OR NEW.max_hours IS DISTINCT FROM OLD.max_hours
           OR NEW.notes IS DISTINCT FROM OLD.notes
           OR NEW.commercial_terms_digest IS DISTINCT FROM OLD.commercial_terms_digest THEN
            RAISE EXCEPTION 'RCV_ERR_WITHDRAW_TERMS_MUTATED: Commercial terms cannot be modified during withdrawal.';
        END IF;

        -- Dispatch evidence must remain unchanged from OLD
        IF NEW.sent_at IS DISTINCT FROM OLD.sent_at
           OR NEW.public_token_jti IS DISTINCT FROM OLD.public_token_jti
           OR NEW.public_token_expires_at IS DISTINCT FROM OLD.public_token_expires_at THEN
            RAISE EXCEPTION 'RCV_ERR_WITHDRAW_DISPATCH_MUTATED: Dispatch and token evidence cannot be modified during withdrawal.';
        END IF;

        -- Revision evidence must remain unchanged from OLD
        IF NEW.revision_notes IS DISTINCT FROM OLD.revision_notes
           OR NEW.revision_requested_at IS DISTINCT FROM OLD.revision_requested_at
           OR NEW.revision_requested_by_user_id IS DISTINCT FROM OLD.revision_requested_by_user_id
           OR NEW.revision_requested_by_name IS DISTINCT FROM OLD.revision_requested_by_name THEN
            RAISE EXCEPTION 'RCV_ERR_WITHDRAW_REVISION_MUTATED: Revision evidence cannot be modified during withdrawal.';
        END IF;

        -- Acceptance and superseded evidence prohibited during withdrawal
        IF NEW.accepted_at IS NOT NULL
           OR NEW.candidate_signature_name IS NOT NULL
           OR NEW.candidate_ip IS NOT NULL
           OR NEW.candidate_user_agent IS NOT NULL
           OR NEW.consent_statement_version IS NOT NULL
           OR NEW.consent_statement_text IS NOT NULL
           OR NEW.consent_statement_digest IS NOT NULL
           OR NEW.superseded_at IS NOT NULL
           OR NEW.superseded_by_version_id IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_WITHDRAW_INVALID_EVIDENCE: Unrelated lifecycle evidence cannot be added during withdrawal.';
        END IF;

        IF NEW.withdrawn_reason IS NULL OR TRIM(NEW.withdrawn_reason) = '' THEN
            RAISE EXCEPTION 'RCV_ERR_WITHDRAW_NO_REASON: Withdrawn reason required.';
        END IF;
        NEW.withdrawn_at := CURRENT_TIMESTAMP;

        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    -- 9, 10. (SENT|REVISION_REQUESTED) -> SUPERSEDED
    IF OLD.status IN ('SENT', 'REVISION_REQUESTED') AND NEW.status = 'SUPERSEDED' THEN
        -- Commercial terms MUST NOT be mutated during supersede
        IF NEW.role IS DISTINCT FROM OLD.role
           OR NEW.project IS DISTINCT FROM OLD.project
           OR NEW.employment_type IS DISTINCT FROM OLD.employment_type
           OR NEW.billing_type IS DISTINCT FROM OLD.billing_type
           OR NEW.currency IS DISTINCT FROM OLD.currency
           OR NEW.rate IS DISTINCT FROM OLD.rate
           OR NEW.start_date IS DISTINCT FROM OLD.start_date
           OR NEW.end_date IS DISTINCT FROM OLD.end_date
           OR NEW.max_hours IS DISTINCT FROM OLD.max_hours
           OR NEW.notes IS DISTINCT FROM OLD.notes
           OR NEW.commercial_terms_digest IS DISTINCT FROM OLD.commercial_terms_digest THEN
            RAISE EXCEPTION 'RCV_ERR_SUPERSEDED_TERMS_MUTATED: Commercial terms cannot be modified during supersede.';
        END IF;

        -- Dispatch evidence must remain unchanged from OLD
        IF NEW.sent_at IS DISTINCT FROM OLD.sent_at
           OR NEW.public_token_jti IS DISTINCT FROM OLD.public_token_jti
           OR NEW.public_token_expires_at IS DISTINCT FROM OLD.public_token_expires_at THEN
            RAISE EXCEPTION 'RCV_ERR_SUPERSEDED_DISPATCH_MUTATED: Dispatch and token evidence cannot be modified during supersede.';
        END IF;

        -- Revision evidence must remain unchanged from OLD
        IF NEW.revision_notes IS DISTINCT FROM OLD.revision_notes
           OR NEW.revision_requested_at IS DISTINCT FROM OLD.revision_requested_at
           OR NEW.revision_requested_by_user_id IS DISTINCT FROM OLD.revision_requested_by_user_id
           OR NEW.revision_requested_by_name IS DISTINCT FROM OLD.revision_requested_by_name THEN
            RAISE EXCEPTION 'RCV_ERR_SUPERSEDED_REVISION_MUTATED: Revision evidence cannot be modified during supersede.';
        END IF;

        -- Acceptance and withdrawal evidence prohibited during supersede
        IF NEW.accepted_at IS NOT NULL
           OR NEW.candidate_signature_name IS NOT NULL
           OR NEW.candidate_ip IS NOT NULL
           OR NEW.candidate_user_agent IS NOT NULL
           OR NEW.consent_statement_version IS NOT NULL
           OR NEW.consent_statement_text IS NOT NULL
           OR NEW.consent_statement_digest IS NOT NULL
           OR NEW.withdrawn_reason IS NOT NULL
           OR NEW.withdrawn_at IS NOT NULL
           OR NEW.withdrawn_by_user_id IS NOT NULL
           OR NEW.withdrawn_by_name IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_SUPERSEDED_INVALID_EVIDENCE: Unrelated lifecycle evidence cannot be added during supersede.';
        END IF;

        IF NEW.superseded_by_version_id IS NULL THEN
            RAISE EXCEPTION 'RCV_ERR_SUPERSEDED_NO_TARGET: superseded_by_version_id required.';
        END IF;
        IF NEW.superseded_by_version_id = OLD.id THEN
            RAISE EXCEPTION 'RCV_ERR_SUPERSEDED_SELF: Record cannot supersede itself.';
        END IF;
        NEW.superseded_at := CURRENT_TIMESTAMP;

        NEW.updated_at := CURRENT_TIMESTAMP;
        RETURN NEW;
    END IF;

    RAISE EXCEPTION 'RCV_ERR_INVALID_TRANSITION: Invalid status transition from % to %.', OLD.status, NEW.status;
END;
$$;

CREATE OR REPLACE FUNCTION trg_rate_card_versions_insert_protect()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_canonical_json TEXT;
    v_computed_digest VARCHAR(64);
BEGIN
    IF NEW.status IS NULL OR NEW.status NOT IN ('DRAFT', 'SENT') THEN
        RAISE EXCEPTION 'RCV_ERR_INVALID_INITIAL_STATUS: New rate card versions must begin in DRAFT or SENT status (received %).', NEW.status;
    END IF;

    IF NEW.reconstructed_timestamp_columns IS NOT NULL THEN
        RAISE EXCEPTION 'RCV_ERR_RECONSTRUCTION_MARKER_PROHIBITED: Only the V12 legacy backfill may mark timestamps as reconstructed.';
    END IF;

    IF NEW.status = 'DRAFT' THEN
        IF NEW.sent_at IS NOT NULL OR NEW.public_token_jti IS NOT NULL OR NEW.public_token_expires_at IS NOT NULL
           OR NEW.commercial_terms_digest IS NOT NULL OR NEW.accepted_at IS NOT NULL
           OR NEW.candidate_signature_name IS NOT NULL OR NEW.candidate_ip IS NOT NULL
           OR NEW.candidate_user_agent IS NOT NULL OR NEW.consent_statement_version IS NOT NULL
           OR NEW.consent_statement_text IS NOT NULL OR NEW.consent_statement_digest IS NOT NULL
           OR NEW.revision_notes IS NOT NULL OR NEW.revision_requested_at IS NOT NULL
           OR NEW.revision_requested_by_user_id IS NOT NULL OR NEW.revision_requested_by_name IS NOT NULL
           OR NEW.withdrawn_reason IS NOT NULL OR NEW.withdrawn_at IS NOT NULL
           OR NEW.withdrawn_by_user_id IS NOT NULL OR NEW.withdrawn_by_name IS NOT NULL
           OR NEW.superseded_at IS NOT NULL OR NEW.superseded_by_version_id IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_DRAFT_EVIDENCE_PROHIBITED: New DRAFT version cannot carry lifecycle evidence.';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.status = 'SENT' THEN
        NEW.sent_at := CURRENT_TIMESTAMP;
        IF NEW.start_date IS NULL THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_NO_START_DATE: Direct SENT insert requires start_date.';
        END IF;
        IF NEW.public_token_jti IS NULL OR TRIM(NEW.public_token_jti) = '' THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_NO_TOKEN: Direct SENT insert requires non-blank public_token_jti.';
        END IF;
        IF NEW.public_token_expires_at IS NULL OR NEW.public_token_expires_at <= CURRENT_TIMESTAMP THEN
            RAISE EXCEPTION 'RCV_ERR_DISPATCH_EXPIRY: Direct SENT insert requires future public_token_expires_at.';
        END IF;

        v_canonical_json := rcv_canonical_commercial_terms_json(
            NEW.application_id, NEW.billing_type, NEW.currency, NEW.employment_type,
            NEW.end_date, NEW.max_hours, NEW.notes, NEW.rate, NEW.rate_card_id,
            NEW.role, NEW.start_date, NEW.version_number
        );
        v_computed_digest := encode(digest(convert_to(v_canonical_json, 'UTF8'), 'sha256'), 'hex');

        IF NEW.commercial_terms_digest IS NOT NULL AND NEW.commercial_terms_digest <> v_computed_digest THEN
            RAISE EXCEPTION 'RCV_ERR_TERMS_DIGEST_MISMATCH: Direct SENT insert commercial_terms_digest does not match PostgreSQL hash.';
        END IF;
        NEW.commercial_terms_digest := v_computed_digest;

        IF NEW.accepted_at IS NOT NULL OR NEW.candidate_signature_name IS NOT NULL
           OR NEW.candidate_ip IS NOT NULL OR NEW.candidate_user_agent IS NOT NULL
           OR NEW.consent_statement_version IS NOT NULL OR NEW.consent_statement_text IS NOT NULL
           OR NEW.consent_statement_digest IS NOT NULL OR NEW.revision_notes IS NOT NULL
           OR NEW.revision_requested_at IS NOT NULL OR NEW.revision_requested_by_user_id IS NOT NULL
           OR NEW.revision_requested_by_name IS NOT NULL OR NEW.withdrawn_reason IS NOT NULL
           OR NEW.withdrawn_at IS NOT NULL OR NEW.withdrawn_by_user_id IS NOT NULL
           OR NEW.withdrawn_by_name IS NOT NULL OR NEW.superseded_at IS NOT NULL
           OR NEW.superseded_by_version_id IS NOT NULL THEN
            RAISE EXCEPTION 'RCV_ERR_SENT_SUBSEQUENT_EVIDENCE: Direct SENT insert cannot carry subsequent lifecycle evidence.';
        END IF;

        RETURN NEW;
    END IF;

    RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION trg_rate_card_versions_no_delete()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'RCV_ERR_DELETE_PROHIBITED: Deletion of rate card version records is forbidden.';
END;
$$;

CREATE OR REPLACE FUNCTION trg_rate_card_versions_no_truncate()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'RCV_ERR_TRUNCATE_PROHIBITED: Truncation of rate card versions table is forbidden.';
END;
$$;

-- 8. Attach Triggers to rate_card_versions
CREATE TRIGGER trg_rcv_protect
    BEFORE UPDATE ON rate_card_versions
    FOR EACH ROW EXECUTE FUNCTION trg_rate_card_versions_protect();

CREATE TRIGGER trg_rcv_insert_protect
    BEFORE INSERT ON rate_card_versions
    FOR EACH ROW EXECUTE FUNCTION trg_rate_card_versions_insert_protect();

CREATE TRIGGER trg_rcv_no_delete
    BEFORE DELETE ON rate_card_versions
    FOR EACH ROW EXECUTE FUNCTION trg_rate_card_versions_no_delete();

CREATE TRIGGER trg_rcv_no_truncate
    BEFORE TRUNCATE ON rate_card_versions
    EXECUTE FUNCTION trg_rate_card_versions_no_truncate();

-- 9. Outbox Evolution (Composite FK & Constraints)
ALTER TABLE offer_outbox ALTER COLUMN offer_id DROP NOT NULL;
ALTER TABLE offer_outbox ADD COLUMN rate_card_id UUID;
ALTER TABLE offer_outbox ADD COLUMN card_version INTEGER;

UPDATE offer_outbox
SET rate_card_id = (payload->>'rateCardId')::uuid,
    card_version = (payload->>'cardVersion')::integer
WHERE event_type IN ('RateCardSent', 'RateCardAccepted');

ALTER TABLE offer_outbox
    ADD CONSTRAINT fk_offer_outbox_rcv_composite
        FOREIGN KEY (rate_card_id, card_version, application_id, tenant_id)
        REFERENCES rate_card_versions (rate_card_id, version_number, application_id, tenant_id)
        ON DELETE RESTRICT;

ALTER TABLE offer_outbox
    ADD CONSTRAINT ck_offer_outbox_target_consistency CHECK (
        (event_type IN ('OfferAccepted', 'OfferDeclined')
         AND offer_id IS NOT NULL
         AND rate_card_id IS NULL
         AND card_version IS NULL
         AND application_id IS NOT NULL
         AND tenant_id IS NOT NULL)
        OR
        (event_type IN ('RateCardSent', 'RateCardAccepted')
         AND rate_card_id IS NOT NULL
         AND card_version IS NOT NULL
         AND card_version >= 1
         AND application_id IS NOT NULL
         AND tenant_id IS NOT NULL)
    );

CREATE UNIQUE INDEX uq_offer_outbox_rate_card_event_version
    ON offer_outbox (rate_card_id, event_type, card_version)
    WHERE rate_card_id IS NOT NULL;

-- 10. Postflight Integrity Assertion
DO $$
DECLARE
    v_cards_count INTEGER;
    v_versions_count INTEGER;
    v_null_pointer_count INTEGER;
BEGIN
    SELECT COUNT(*) INTO v_cards_count FROM rate_cards;
    SELECT COUNT(*) INTO v_versions_count FROM rate_card_versions;
    SELECT COUNT(*) INTO v_null_pointer_count FROM rate_cards WHERE current_version_id IS NULL;

    IF v_cards_count <> v_versions_count OR v_null_pointer_count > 0 THEN
        RAISE EXCEPTION 'V12 Postflight Verification Failed: rate_cards=%, versions=%, unlinked_cards=%',
            v_cards_count, v_versions_count, v_null_pointer_count;
    END IF;
END $$;

