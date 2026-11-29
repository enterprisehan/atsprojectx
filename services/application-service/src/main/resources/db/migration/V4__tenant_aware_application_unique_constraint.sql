ALTER TABLE applications
DROP CONSTRAINT IF EXISTS uk_application_candidate_job;

ALTER TABLE applications
    ADD CONSTRAINT uk_application_tenant_candidate_job
        UNIQUE (tenant_id, candidate_id, job_id);