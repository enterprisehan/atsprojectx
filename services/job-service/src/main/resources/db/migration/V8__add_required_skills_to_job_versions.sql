-- job_versions previously snapshotted preferred_skills as flattened TEXT but
-- silently dropped required_skills entirely from every version's history.
-- Mirror the same flat-TEXT pattern already used for preferred_skills so a
-- version's required skills at the time of that edit are recoverable.
ALTER TABLE job_versions ADD COLUMN required_skills TEXT;
