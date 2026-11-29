-- File: services/candidate-service/src/main/resources/db/migration/V4__candidate_deduplication_unique_constraint.sql

-- 1. Drop the non-unique composite index created in V3
DROP INDEX IF EXISTS ix_candidates_tenant_email;

-- 2. Add database unique constraint on (tenant_id, email)
ALTER TABLE candidates
    ADD CONSTRAINT uq_candidates_tenant_email UNIQUE (tenant_id, email);

-- 3. Add functional unique index on normalized email (tenant_id, LOWER(TRIM(email)))
CREATE UNIQUE INDEX IF NOT EXISTS uq_candidates_tenant_email_norm
    ON candidates (tenant_id, LOWER(TRIM(email)));
