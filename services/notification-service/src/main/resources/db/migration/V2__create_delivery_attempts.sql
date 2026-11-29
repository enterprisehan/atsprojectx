-- Delivery attempts (Phase 11C step 7).
--
-- One row per attempt to deliver one notification through the configured
-- ChannelProvider. A row is written STARTED when the dispatcher claims the
-- notification and completed with the provider's result; it never holds the
-- recipient's address, variables, links or any credential.
--
-- notification_id is a scalar reference to this service's own notifications
-- table, kept without a foreign key (the dispatcher owns the relationship);
-- there are no references into any other service. tenant_id is copied from
-- the notification so every business table stays tenant-scoped.
--
-- Retry scheduling (next attempt time, attempt limits) is deliberately absent:
-- it belongs to a later phase.

CREATE TABLE delivery_attempts (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    notification_id UUID NOT NULL,
    attempt_number INTEGER NOT NULL,

    provider VARCHAR(50) NOT NULL,
    status VARCHAR(30) NOT NULL,

    provider_message_id VARCHAR(255),
    -- A short fixed code and a safe, bounded description — never a provider
    -- response body, stack trace or credential.
    error_code VARCHAR(50),
    error_message VARCHAR(500),

    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_delivery_attempts_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_delivery_attempts_attempt_number_positive CHECK (attempt_number > 0),
    CONSTRAINT ck_delivery_attempts_provider_not_blank CHECK (TRIM(provider) <> ''),
    CONSTRAINT ck_delivery_attempts_status
        CHECK (status IN ('STARTED', 'SUCCEEDED', 'RETRYABLE_FAILURE', 'PERMANENT_FAILURE')),
    -- Only a running attempt lacks a completion time, and it can't finish before it started.
    CONSTRAINT ck_delivery_attempts_completed_at
        CHECK ((status = 'STARTED') = (completed_at IS NULL)),
    CONSTRAINT ck_delivery_attempts_completed_after_started
        CHECK (completed_at IS NULL OR completed_at >= started_at),
    -- Failures always carry a code; started and succeeded attempts carry no error at all.
    CONSTRAINT ck_delivery_attempts_error_fields CHECK (
        (status IN ('RETRYABLE_FAILURE', 'PERMANENT_FAILURE') AND error_code IS NOT NULL)
        OR (status IN ('STARTED', 'SUCCEEDED') AND error_code IS NULL AND error_message IS NULL)
    ),
    -- Only a successful attempt has a provider message ID.
    CONSTRAINT ck_delivery_attempts_provider_message_id
        CHECK (provider_message_id IS NULL OR status = 'SUCCEEDED'),

    -- Attempt numbers are unique per notification. Its index also serves
    -- lookups by notification_id (the leading column).
    CONSTRAINT uq_delivery_attempts_notification_attempt UNIQUE (notification_id, attempt_number)
);

-- At most ONE running attempt per notification, whatever the dispatchers do.
CREATE UNIQUE INDEX uq_delivery_attempts_one_started
    ON delivery_attempts (notification_id)
    WHERE status = 'STARTED';

CREATE INDEX ix_delivery_attempts_status_started_at
    ON delivery_attempts (status, started_at);

CREATE INDEX ix_delivery_attempts_tenant_notification
    ON delivery_attempts (tenant_id, notification_id);


-- Notification status grows from intake-only to the dispatcher outcome:
--   QUEUED      ready for delivery
--   PROCESSING  claimed by one dispatcher (atomic conditional UPDATE)
--   SENT        the provider reported SUCCESS
--   FAILED      the attempt finished without success; the attempt row says
--               whether it was retryable. Nothing re-queues it yet.
ALTER TABLE notifications DROP CONSTRAINT ck_notifications_status;
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_status
    CHECK (status IN ('QUEUED', 'PROCESSING', 'SENT', 'FAILED'));

-- Dispatcher pick-up: oldest QUEUED notification across tenants.
CREATE INDEX ix_notifications_status_created_at
    ON notifications (status, created_at);
