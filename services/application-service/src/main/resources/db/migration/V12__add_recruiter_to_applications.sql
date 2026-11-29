-- Track recruiter ownership on applications
ALTER TABLE applications
    ADD COLUMN recruiter VARCHAR(100),
    ADD COLUMN recruiter_user_id INTEGER;

CREATE INDEX ix_applications_tenant_recruiter
    ON applications (tenant_id, recruiter);

CREATE INDEX ix_applications_tenant_recruiter_user_id
    ON applications (tenant_id, recruiter_user_id);
