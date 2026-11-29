-- Adds the requisition's client/company field, required by the frontend
-- (Requirements.jsx, RequirementForm.jsx) but missing from Job Service's
-- domain model up to this point (Job.java, JobResponse and V1-V9 never
-- defined it). Nullable at the DB level, like every other column added
-- after the table's initial creation (see V3), since existing rows have no
-- value to backfill; the field is required going forward only at the
-- CreateJobRequest validation layer.
ALTER TABLE jobs ADD COLUMN client VARCHAR(200);
