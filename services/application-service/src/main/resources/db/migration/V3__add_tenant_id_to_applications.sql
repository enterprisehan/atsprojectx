ALTER TABLE applications
    ADD COLUMN tenant_id VARCHAR(100);

UPDATE applications
SET tenant_id = 'default'
WHERE tenant_id IS NULL;

ALTER TABLE applications
    ALTER COLUMN tenant_id SET NOT NULL;

CREATE INDEX idx_applications_tenant_id
    ON applications (tenant_id);

CREATE INDEX idx_applications_tenant_candidate
    ON applications (tenant_id, candidate_id);

CREATE INDEX idx_applications_tenant_job
    ON applications (tenant_id, job_id);