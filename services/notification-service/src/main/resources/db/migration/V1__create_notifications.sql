-- Notification Service owns notification intake data (Phase 11B).
--
-- One row is one notification a producer asked for: one recipient, one type,
-- for one producer event. tenant_id and source_service come from the verified
-- service token, never from a request body. recipient_id is a scalar
-- reference into the producer's or auth-service's data — deliberately no
-- foreign keys across services, and no business columns (offer, candidate,
-- job, salary, ...): the service stays generic.
--
-- variables holds template variables; secure_links holds opaque resolver
-- references only. Neither may ever contain a bearer token, a public review
-- or activation token, a JTI credential or a URL carrying such a secret.
--
-- Delivery state (attempts, dispatcher fields, delivery_attempt) arrives in
-- Phase 11C; until then QUEUED is the only status.

CREATE TABLE notifications (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    source_service VARCHAR(100) NOT NULL,
    source_event_id UUID NOT NULL,

    notification_type VARCHAR(100) NOT NULL,
    template_version INTEGER,

    recipient_type VARCHAR(30) NOT NULL,
    recipient_id VARCHAR(100) NOT NULL,
    -- 320 = the RFC 5321 maximum (64-character local part + @ + 255-character domain).
    recipient_email VARCHAR(320) NOT NULL,
    recipient_name VARCHAR(255),

    variables JSONB NOT NULL,
    secure_links JSONB,

    status VARCHAR(30) NOT NULL,
    correlation_id VARCHAR(100),
    occurred_at TIMESTAMPTZ NOT NULL,

    -- SHA-256 hex of the normalized request: tells an idempotent repeat
    -- (same fingerprint) from a conflicting reuse of the same identity.
    request_fingerprint VARCHAR(64) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_notifications_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_notifications_source_service_not_blank CHECK (TRIM(source_service) <> ''),
    CONSTRAINT ck_notifications_notification_type_not_blank CHECK (TRIM(notification_type) <> ''),
    CONSTRAINT ck_notifications_template_version_positive
        CHECK (template_version IS NULL OR template_version > 0),
    CONSTRAINT ck_notifications_recipient_type CHECK (recipient_type IN ('CANDIDATE', 'USER')),
    CONSTRAINT ck_notifications_recipient_id_not_blank CHECK (TRIM(recipient_id) <> ''),
    CONSTRAINT ck_notifications_recipient_email_not_blank CHECK (TRIM(recipient_email) <> ''),
    CONSTRAINT ck_notifications_recipient_name_not_blank
        CHECK (recipient_name IS NULL OR TRIM(recipient_name) <> ''),
    -- Phase 11B: intake only. Phase 11C widens this with the delivery statuses.
    CONSTRAINT ck_notifications_status CHECK (status IN ('QUEUED')),
    CONSTRAINT ck_notifications_request_fingerprint_not_blank CHECK (TRIM(request_fingerprint) <> ''),

    -- The durable intake idempotency key. request_fingerprint is deliberately
    -- NOT part of it: the same identity with different content must collide.
    CONSTRAINT uq_notifications_idempotency UNIQUE (
        tenant_id, source_service, source_event_id, notification_type, recipient_type, recipient_id
    )
);

-- (tenant_id, created_at) also serves tenant-only lookups via its leading column.
CREATE INDEX ix_notifications_tenant_created_at
    ON notifications (tenant_id, created_at);

CREATE INDEX ix_notifications_tenant_status_created_at
    ON notifications (tenant_id, status, created_at);

CREATE INDEX ix_notifications_tenant_recipient
    ON notifications (tenant_id, recipient_type, recipient_id);

-- No separate (tenant_id, source_service, source_event_id) index: those are
-- the leading columns of uq_notifications_idempotency, whose index already
-- serves that lookup. A second index would only add write cost.
