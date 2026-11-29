-- Transactional outbox for offer outcomes (Phase 10B).
--
-- A row is written in the SAME transaction that moves an offer PENDING ->
-- ACCEPTED / DECLINED, so the outcome and the record that Application
-- Service still has to be told about it commit (or roll back) together. A
-- later relay delivers PENDING rows; nothing in this service calls another
-- service inside that transaction.
--
-- id is the event ID: the idempotency key Application Service sees and the
-- eventId inside payload. payload holds only what Application Service needs —
-- never the public token, its JTI, salary, names or documents.
--
-- application_id is a scalar reference into application-service's database —
-- deliberately no foreign key across services. offer_id references this
-- service's own offers table.

CREATE TABLE offer_outbox (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    offer_id UUID NOT NULL,
    application_id UUID NOT NULL,

    event_type VARCHAR(50) NOT NULL,
    event_version INTEGER NOT NULL,
    payload JSONB NOT NULL,

    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,

    CONSTRAINT ck_offer_outbox_event_type CHECK (event_type IN ('OfferAccepted', 'OfferDeclined')),
    CONSTRAINT ck_offer_outbox_event_version CHECK (event_version > 0),
    CONSTRAINT ck_offer_outbox_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_offer_outbox_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_offer_outbox_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),

    -- Same-service FK. Offers are never deleted by the application; CASCADE
    -- only keeps a manual cleanup of an offer from being blocked by its events.
    CONSTRAINT fk_offer_outbox_offer
        FOREIGN KEY (offer_id) REFERENCES offers (id) ON DELETE CASCADE,

    -- An offer has one terminal outcome, so at most one event of each type.
    CONSTRAINT uq_offer_outbox_offer_event_type UNIQUE (offer_id, event_type)
);

-- Relay selection: due PENDING rows, oldest first.
CREATE INDEX ix_offer_outbox_status_next_attempt
    ON offer_outbox (status, next_attempt_at);
