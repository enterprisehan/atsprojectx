-- Migration V14: transactional outbox for durable audit event delivery
--
-- Critical application mutations (created, status transitions, logistics, JD confirmation)
-- persist an audit record in the SAME database transaction as the business entity.
-- If the business change commits, the audit event commits. If it rolls back,
-- the audit event is never persisted.
--
-- A background relay delivers due PENDING records to audit-service with
-- bounded retries, exponential backoff, and idempotent deduplication by event_id.

CREATE TABLE audit_outbox (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    tenant_id VARCHAR(100) NOT NULL,
    action VARCHAR(64) NOT NULL,
    module VARCHAR(64) NOT NULL,
    entity_type VARCHAR(64) NOT NULL,
    entity_id VARCHAR(128),
    actor_id INTEGER,
    actor_name VARCHAR(150),
    actor_role VARCHAR(64),
    previous_value TEXT,
    new_value TEXT,
    reason TEXT,
    detail TEXT,
    outcome VARCHAR(32) NOT NULL DEFAULT 'SUCCESS',
    source_service VARCHAR(64) NOT NULL DEFAULT 'application-service',
    correlation_id VARCHAR(128),
    ip_address VARCHAR(45),
    user_agent VARCHAR(500),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error VARCHAR(500),
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,

    CONSTRAINT ck_audit_outbox_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED'))
);

CREATE INDEX idx_audit_outbox_due ON audit_outbox (status, next_attempt_at) WHERE status = 'PENDING';
