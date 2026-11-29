CREATE TABLE application_status_history (
    id UUID PRIMARY KEY,

    application_id UUID NOT NULL,
    tenant_id VARCHAR(100) NOT NULL,

    from_status VARCHAR(50),
    to_status VARCHAR(50) NOT NULL,
    action VARCHAR(50),
    reason TEXT,

    actor_user_id INTEGER,
    actor_role VARCHAR(50),
    correlation_id VARCHAR(100),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_app_status_history_application
        FOREIGN KEY (application_id)
        REFERENCES applications (id)
        ON DELETE CASCADE
);

CREATE INDEX ix_app_status_history_tenant_app
    ON application_status_history (tenant_id, application_id);

CREATE INDEX ix_app_status_history_created_at
    ON application_status_history (created_at);
