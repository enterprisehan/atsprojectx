-- Migration V9: event-level idempotency for service-to-service candidate
-- provisioning (Candidate Lifecycle Step 4).
--
-- Application Service delivers each provisioning request from a durable
-- outbox and may send the same event more than once (lost response, retry,
-- restart). The first delivery of an event claims its event_id here, inside
-- the provisioning transaction, and records the outcome; every later delivery
-- of that event_id replays the stored outcome without running provisioning
-- again — so a retry can never create a second account or issue a second
-- activation token (and therefore never a second activation email).
--
-- Only identifiers and the outcome are stored: no email, name, token or hash.
-- If provisioning fails, the claim rolls back with it and the event can be
-- retried from scratch.

CREATE TABLE candidate_provisioning_events (
    event_id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,
    source_service VARCHAR(50) NOT NULL,
    candidate_id INTEGER NOT NULL,
    user_id INTEGER,
    outcome VARCHAR(40),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,

    CONSTRAINT ck_candidate_provisioning_events_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_candidate_provisioning_events_candidate_id CHECK (candidate_id > 0),
    CONSTRAINT ck_candidate_provisioning_events_outcome
        CHECK (outcome IS NULL OR outcome IN ('CREATED', 'ALREADY_ACTIVE', 'PENDING_ACTIVATION', 'ACTIVATION_TOKEN_CREATED')),
    CONSTRAINT fk_candidate_provisioning_events_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
);

CREATE INDEX ix_candidate_provisioning_events_tenant_candidate
    ON candidate_provisioning_events (tenant_id, candidate_id);
