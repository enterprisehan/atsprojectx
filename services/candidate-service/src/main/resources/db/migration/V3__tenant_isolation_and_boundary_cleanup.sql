-- File: services/candidate-service/src/main/resources/db/migration/V3__tenant_isolation_and_boundary_cleanup.sql

-- 1. Ensure DeletedCandidate has tenant_id for tenant isolation
ALTER TABLE deletedcandidate
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(100) NOT NULL DEFAULT 'default';

-- 2. Add tenant isolation indexes on deletedcandidate
CREATE INDEX IF NOT EXISTS ix_deletedcandidate_tenant_id
    ON deletedcandidate (tenant_id);

-- 3. Add composite tenant indexes on candidates
CREATE INDEX IF NOT EXISTS ix_candidates_tenant_id
    ON candidates (tenant_id);

CREATE INDEX IF NOT EXISTS ix_candidates_tenant_email
    ON candidates (tenant_id, email);

CREATE INDEX IF NOT EXISTS ix_candidates_tenant_recruiter
    ON candidates (tenant_id, recruiter);

-- 4. Remove obsolete workflow-specific indexes
DROP INDEX IF EXISTS ix_candidates_status_recruiter;
DROP INDEX IF EXISTS ix_candidates_job_id_status;
DROP INDEX IF EXISTS ix_candidates_job_id;
