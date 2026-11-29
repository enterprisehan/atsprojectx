-- Rename ownership/audit columns to match the expanded domain model
ALTER TABLE jobs RENAME COLUMN owner_user_id TO hiring_manager_user_id;
ALTER TABLE jobs RENAME COLUMN created_by TO created_by_user_id;
ALTER TABLE jobs RENAME COLUMN updated_by TO updated_by_user_id;

ALTER TABLE jobs RENAME CONSTRAINT ck_jobs_status TO ck_jobs_status_old;
ALTER TABLE jobs DROP CONSTRAINT ck_jobs_status_old;

-- Existing lifecycle values that no longer exist map to their closest new-lifecycle equivalent
UPDATE jobs SET status = 'ON_HOLD' WHERE status = 'PAUSED';
UPDATE jobs SET status = 'ARCHIVED' WHERE status = 'CANCELLED';

ALTER TABLE jobs ADD CONSTRAINT ck_jobs_status
    CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'PUBLISHED', 'ON_HOLD', 'CLOSED', 'ARCHIVED'));

ALTER TABLE jobs DROP COLUMN education_requirement;

ALTER TABLE jobs ADD COLUMN shift_timings VARCHAR(100);
ALTER TABLE jobs ADD COLUMN notice_period VARCHAR(100);
ALTER TABLE jobs ADD COLUMN contract_duration_months INTEGER;
ALTER TABLE jobs ADD COLUMN job_duration VARCHAR(100);
ALTER TABLE jobs ADD COLUMN number_of_positions INTEGER NOT NULL DEFAULT 1;
ALTER TABLE jobs ADD COLUMN responsibilities TEXT;
ALTER TABLE jobs ADD COLUMN must_have TEXT;
ALTER TABLE jobs ADD COLUMN nice_to_have TEXT;
ALTER TABLE jobs ADD COLUMN approval_notes TEXT;
ALTER TABLE jobs ADD COLUMN application_questions JSONB;

ALTER TABLE jobs ADD CONSTRAINT ck_jobs_number_of_positions CHECK (number_of_positions > 0);

ALTER INDEX ix_jobs_owner_user_id RENAME TO ix_jobs_hiring_manager_user_id;
