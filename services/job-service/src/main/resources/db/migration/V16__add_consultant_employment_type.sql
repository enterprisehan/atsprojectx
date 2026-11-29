-- Decision A of the Python migration plan (Batch 2): CONSULTANT joins the job
-- employment types, matching offer-service. Widening a CHECK is backward
-- compatible: every existing row already satisfies the narrower set.
-- job_versions.employment_type has no CHECK and needs no change.
ALTER TABLE jobs DROP CONSTRAINT ck_jobs_employment_type;

ALTER TABLE jobs ADD CONSTRAINT ck_jobs_employment_type
    CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'CONSULTANT', 'INTERNSHIP', 'TEMPORARY'));
