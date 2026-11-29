-- Rate cards: the commercial terms negotiated for one candidate after they
-- accepted an offer (Batch 2 of the Python migration plan; legacy rate_cards).
-- A card always names the ACCEPTED offer it is written against; the offer is a
-- real foreign key because both live in offer_db. application_id, candidate_id
-- and job_id are copied from that offer, as scalar references.
--
-- Which status may follow which, which fields go with which billing basis, and
-- the "offer is ACCEPTED, same candidate, same tenant" rule live in the
-- service layer (RateCardRules, RateCardService). The checks below only hold
-- what must never be stored.

CREATE TABLE rate_cards (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    offer_id UUID NOT NULL REFERENCES offers (id),
    application_id UUID NOT NULL,
    candidate_id INTEGER NOT NULL,
    job_id UUID NOT NULL,

    role VARCHAR(150),
    project VARCHAR(150),
    employment_type VARCHAR(20) NOT NULL,
    billing_type VARCHAR(10) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    rate NUMERIC(12, 2) NOT NULL,
    start_date DATE,
    end_date DATE,
    max_hours INTEGER,
    notes VARCHAR(4000),

    status VARCHAR(20) NOT NULL,
    version INTEGER NOT NULL DEFAULT 1,

    created_by_user_id INTEGER NOT NULL,
    created_by_name VARCHAR(255),

    sent_at TIMESTAMPTZ,
    accepted_at TIMESTAMPTZ,
    revision_notes VARCHAR(2000),
    withdrawn_reason VARCHAR(2000),
    superseded_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_rate_cards_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_rate_cards_status
        CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REVISION_REQUESTED', 'WITHDRAWN')),
    CONSTRAINT ck_rate_cards_employment_type
        CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'CONSULTANT',
                                   'INTERNSHIP', 'TEMPORARY', 'FREELANCER')),
    -- The legacy vocabulary; the Freelancer Portal validates against its own copy.
    CONSTRAINT ck_rate_cards_billing_type
        CHECK (billing_type IN ('HOURLY', 'DAILY', 'WEEKLY', 'MONTHLY', 'FIXED')),
    CONSTRAINT ck_rate_cards_currency_iso CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_rate_cards_rate_positive CHECK (rate > 0),
    CONSTRAINT ck_rate_cards_max_hours_positive CHECK (max_hours IS NULL OR max_hours > 0),
    CONSTRAINT ck_rate_cards_dates CHECK (end_date IS NULL OR start_date IS NULL OR end_date >= start_date),
    CONSTRAINT ck_rate_cards_version_positive CHECK (version >= 1)
);

-- One card in play per candidate, as legacy active_for_candidate: DRAFT, SENT,
-- REVISION_REQUESTED and ACCEPTED. ACCEPTED is included so exactly one binding
-- card exists per candidate; only WITHDRAWN frees the slot. Also closes the race
-- between two concurrent creates.
CREATE UNIQUE INDEX uq_rate_cards_tenant_candidate_live
    ON rate_cards (tenant_id, candidate_id)
    WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED');

CREATE INDEX ix_rate_cards_tenant_candidate_created_at
    ON rate_cards (tenant_id, candidate_id, created_at);

CREATE INDEX ix_rate_cards_tenant_offer
    ON rate_cards (tenant_id, offer_id);

CREATE INDEX ix_rate_cards_tenant_status_created_at
    ON rate_cards (tenant_id, status, created_at);

-- Append-only history of every action on a card (legacy wrote these to its shared
-- activity_log). Kept here until an audit service exists to receive them.
CREATE TABLE rate_card_events (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,
    rate_card_id UUID NOT NULL REFERENCES rate_cards (id),
    action VARCHAR(40) NOT NULL,
    card_version INTEGER NOT NULL,
    actor_user_id INTEGER,
    actor_name VARCHAR(255),
    detail VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_rate_card_events_action
        CHECK (action IN ('CREATED', 'UPDATED', 'SENT', 'REISSUED', 'WITHDRAWN',
                          'ACCEPTED_ON_BEHALF', 'REVISION_REQUESTED_ON_BEHALF'))
);

CREATE INDEX ix_rate_card_events_tenant_card_created_at
    ON rate_card_events (tenant_id, rate_card_id, created_at);
