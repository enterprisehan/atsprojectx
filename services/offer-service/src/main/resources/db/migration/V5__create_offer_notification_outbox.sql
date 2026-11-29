-- Transactional outbox for notifications Offer Service asks Notification
-- Service to send (Phase 11B step 10B). Same conventions as offer_outbox (V3),
-- but a separate table: the existing offer-outcome relay delivers offer_outbox
-- to Application Service and must never see these rows.
--
-- A row is written in the SAME transaction that creates the offer, so the
-- offer and its OFFER_REVIEW_LINK notification commit (or roll back) together.
-- Nothing delivers these rows yet — the relay to Notification Service is a
-- later step; they wait PENDING.
--
-- id is the event ID: Notification Service's idempotency key and the eventId
-- inside payload. payload is the Notification intake request body exactly as
-- it will be sent. It never contains the review URL, the signed token, its
-- JTI, the salary or any secret — only the opaque secure-link reference.
--
-- application_id, candidate_id and job_id are scalar references into other
-- services' databases — deliberately no foreign keys across services.

CREATE TABLE offer_notification_outbox (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    offer_id UUID NOT NULL,
    application_id UUID NOT NULL,
    candidate_id INTEGER NOT NULL,
    job_id UUID NOT NULL,

    notification_type VARCHAR(50) NOT NULL,
    event_version INTEGER NOT NULL,
    recipient_type VARCHAR(20) NOT NULL,
    recipient_id VARCHAR(100) NOT NULL,
    link_ref VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,

    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,

    CONSTRAINT ck_offer_notification_outbox_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_offer_notification_outbox_type CHECK (notification_type IN ('OFFER_REVIEW_LINK')),
    CONSTRAINT ck_offer_notification_outbox_event_version CHECK (event_version > 0),
    CONSTRAINT ck_offer_notification_outbox_recipient_type CHECK (recipient_type IN ('CANDIDATE')),
    CONSTRAINT ck_offer_notification_outbox_recipient_id_not_blank CHECK (TRIM(recipient_id) <> ''),
    CONSTRAINT ck_offer_notification_outbox_link_ref CHECK (link_ref ~ '^ofr-[0-9a-f]{32}$'),
    CONSTRAINT ck_offer_notification_outbox_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_offer_notification_outbox_attempts CHECK (attempts >= 0),
    -- Defence in depth: no URL, compact JWT, token parameter or bearer value can be stored.
    CONSTRAINT ck_offer_notification_outbox_payload_no_link_material CHECK (
        payload::text !~ '://'
        AND payload::text !~ 'eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.'
        AND payload::text !~* '[?&]token='
        AND payload::text !~* 'bearer '
    ),

    -- Same-service FKs. CASCADE only keeps a manual cleanup of an offer from being blocked.
    CONSTRAINT fk_offer_notification_outbox_offer
        FOREIGN KEY (offer_id) REFERENCES offers (id) ON DELETE CASCADE,
    CONSTRAINT fk_offer_notification_outbox_link_ref
        FOREIGN KEY (link_ref) REFERENCES offer_review_link_refs (link_ref) ON DELETE CASCADE,

    -- One review-link notification per offer, however often creation is retried.
    CONSTRAINT uq_offer_notification_outbox_offer_type UNIQUE (offer_id, notification_type)
);

-- Future relay selection: due PENDING rows, oldest first.
CREATE INDEX ix_offer_notification_outbox_status_next_attempt
    ON offer_notification_outbox (status, next_attempt_at);

CREATE INDEX ix_offer_notification_outbox_tenant_offer
    ON offer_notification_outbox (tenant_id, offer_id);
