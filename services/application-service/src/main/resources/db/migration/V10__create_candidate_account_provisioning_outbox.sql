-- Migration V10: durable candidate account provisioning (Candidate Lifecycle Step 4).
--
-- Transactional outbox. A row is written in the SAME transaction as the
-- application status change that triggers provisioning (SCREENING_SELECTED,
-- SELECTED), so the status change and the provisioning request commit — or
-- roll back — together. A relay then delivers it to auth-service's
-- POST /internal/v1/candidate-accounts/provision with an Application Service
-- token, retrying transient failures under bounded backoff
-- (same conventions as offer-service's offer_outbox / offer_notification_outbox).
--
-- id is the event ID — auth-service's idempotency key, sent on every attempt.
-- Identifiers only: the candidate's name and email are fetched from
-- candidate-service at send time and never stored here; no password, token,
-- JWT or secret ever is. candidate_id is a scalar reference into
-- candidate-service's database — no cross-service foreign key.
--
-- One row per application: re-entering a trigger status while a row exists
-- does nothing, except that a FAILED row is re-armed (PENDING, attempts reset)
-- so a later trigger can retry it.

CREATE TABLE candidate_account_provisioning_outbox (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    application_id UUID NOT NULL,
    candidate_id INTEGER NOT NULL,

    event_type VARCHAR(50) NOT NULL,
    event_version INTEGER NOT NULL,
    trigger_status VARCHAR(50) NOT NULL,

    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error TEXT,
    -- auth-service's outcome once DELIVERED (CREATED, ALREADY_ACTIVE, ...).
    outcome VARCHAR(40),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,

    CONSTRAINT ck_cap_outbox_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_cap_outbox_candidate_id CHECK (candidate_id > 0),
    CONSTRAINT ck_cap_outbox_event_type CHECK (event_type IN ('CANDIDATE_ACCOUNT_PROVISIONING_REQUESTED')),
    CONSTRAINT ck_cap_outbox_event_version CHECK (event_version > 0),
    CONSTRAINT ck_cap_outbox_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_cap_outbox_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_cap_outbox_delivered CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL)),

    -- Same-service FK only.
    CONSTRAINT fk_cap_outbox_application
        FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,

    CONSTRAINT uq_cap_outbox_application UNIQUE (application_id)
);

-- Relay selection: due PENDING rows, oldest first.
CREATE INDEX ix_cap_outbox_status_next_attempt
    ON candidate_account_provisioning_outbox (status, next_attempt_at);

-- Operator views are tenant scoped.
CREATE INDEX ix_cap_outbox_tenant_status
    ON candidate_account_provisioning_outbox (tenant_id, status, updated_at);
