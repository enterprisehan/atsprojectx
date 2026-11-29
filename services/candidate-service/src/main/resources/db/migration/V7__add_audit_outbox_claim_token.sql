-- Migration: Add claim_token and claim_expires_at to audit_outbox for safe distributed relay claiming and fencing
ALTER TABLE audit_outbox ADD COLUMN IF NOT EXISTS claim_token UUID;
ALTER TABLE audit_outbox ADD COLUMN IF NOT EXISTS claim_expires_at TIMESTAMPTZ;

ALTER TABLE audit_outbox DROP CONSTRAINT IF EXISTS ck_candidate_audit_outbox_status;
ALTER TABLE audit_outbox ADD CONSTRAINT ck_candidate_audit_outbox_status CHECK (status IN ('PENDING', 'PROCESSING', 'DELIVERED', 'FAILED'));

CREATE INDEX IF NOT EXISTS idx_candidate_audit_outbox_claim ON audit_outbox (id, claim_token) WHERE status = 'PENDING';
CREATE INDEX IF NOT EXISTS idx_candidate_audit_outbox_claim_expires ON audit_outbox (claim_expires_at) WHERE status = 'PENDING';
