CREATE TABLE audit_events (
    id BIGSERIAL PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    tenant_id VARCHAR(64) NULL,
    actor_id INTEGER NULL,
    actor_name VARCHAR(150) NULL,
    actor_role VARCHAR(64) NULL,
    action VARCHAR(64) NOT NULL,
    module VARCHAR(64) NOT NULL,
    entity_type VARCHAR(64) NOT NULL,
    entity_id VARCHAR(128) NULL,
    previous_value TEXT NULL,
    new_value TEXT NULL,
    reason TEXT NULL,
    detail TEXT NULL,
    outcome VARCHAR(32) NOT NULL DEFAULT 'SUCCESS',
    source_service VARCHAR(64) NOT NULL,
    correlation_id VARCHAR(128) NULL,
    ip_address VARCHAR(45) NULL,
    user_agent VARCHAR(500) NULL,
    metadata JSONB NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    ingested_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_events_tenant_occurred ON audit_events (tenant_id, occurred_at DESC);
CREATE INDEX idx_audit_events_entity ON audit_events (tenant_id, entity_type, entity_id, occurred_at DESC);
CREATE INDEX idx_audit_events_actor ON audit_events (tenant_id, actor_id, occurred_at DESC);
CREATE INDEX idx_audit_events_action ON audit_events (tenant_id, action, occurred_at DESC);
CREATE INDEX idx_audit_events_source ON audit_events (tenant_id, source_service, occurred_at DESC);
