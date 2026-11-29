-- P0 (employment-type foundation), decisions D1/D2: FREELANCER becomes a job
-- employment type of its own and TEMPORARY stays. Widening a CHECK is
-- backward compatible: every existing row already satisfies the narrower set.
--
-- No data is converted. Requisitions the old form saved as "Freelancer" are
-- stored as TEMPORARY and keep that value until HR reclassifies them, using
-- the read-only audit in docs/migration/audit/.
-- job_versions.employment_type has no CHECK and needs no change.
ALTER TABLE jobs DROP CONSTRAINT ck_jobs_employment_type;

ALTER TABLE jobs ADD CONSTRAINT ck_jobs_employment_type
    CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'CONSULTANT', 'INTERNSHIP', 'TEMPORARY',
                               'FREELANCER'));
