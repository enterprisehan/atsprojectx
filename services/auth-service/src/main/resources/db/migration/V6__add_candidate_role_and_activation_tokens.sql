-- Migration V6: Add CANDIDATE role and candidate_activation_tokens table

-- 1. Expand username column size so any valid email (up to 100 chars) can be used as username
ALTER TABLE users
    ALTER COLUMN username TYPE VARCHAR(100);

-- 2. Insert built-in CANDIDATE role for any existing tenant
INSERT INTO role_defs (tenant_id, name, label, description, modules, is_admin, is_builtin, is_active)
SELECT DISTINCT tenant_id, 'CANDIDATE', 'Candidate', 'Candidate with access to personal application portal.', '["candidate_portal"]', FALSE, TRUE, TRUE
FROM role_defs
ON CONFLICT (tenant_id, name) DO NOTHING;

-- 3. Create candidate_activation_tokens table for secure, hashed, one-time activation tokens
CREATE TABLE candidate_activation_tokens (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tenant_id VARCHAR(100) NOT NULL,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_candidate_activation_tokens_hash ON candidate_activation_tokens (token_hash);
CREATE INDEX ix_candidate_activation_tokens_user ON candidate_activation_tokens (user_id);
CREATE INDEX ix_candidate_activation_tokens_tenant ON candidate_activation_tokens (tenant_id);
