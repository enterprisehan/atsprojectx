-- Multi-tenancy (ticket §14). Python has no tenant concept at all; this is net-new.
-- Shape matches the existing job-service convention (tenant_id VARCHAR(100), no
-- separate tenants table) so the platform has one tenancy model, not two.
ALTER TABLE users
    ADD COLUMN tenant_id VARCHAR(100) NOT NULL DEFAULT 'default';

ALTER TABLE users
    ALTER COLUMN tenant_id DROP DEFAULT;

CREATE INDEX ix_users_tenant_id
    ON users (tenant_id);

CREATE INDEX ix_users_tenant_username
    ON users (tenant_id, username);

-- Session tracking parity with Python's UserSession model (app/models/user_session.py):
-- refresh_tokens already carries token-hash/rotation/expiry; add the per-session
-- client metadata Python also records.
ALTER TABLE refresh_tokens
    ADD COLUMN ip_address VARCHAR(64),
    ADD COLUMN user_agent VARCHAR(500);
