-- The Python reference allows a (candidate_id, job_id) pair to have more than
-- one Application row, as long as at most one of them is the live/canonical
-- row (is_duplicate = false) — historical rows found to duplicate an earlier
-- application stay on record with is_duplicate = true instead of being
-- rejected or deleted. A plain full-table unique constraint (V4) cannot
-- express this: it rejects a second row outright regardless of the
-- is_duplicate flag, which makes that flag/workflow permanently unusable.
--
-- Replaced with a partial unique index that only constrains the live rows.
ALTER TABLE applications
    DROP CONSTRAINT IF EXISTS uk_application_tenant_candidate_job;

CREATE UNIQUE INDEX uk_application_tenant_candidate_job_live
    ON applications (tenant_id, candidate_id, job_id)
    WHERE NOT is_duplicate;
