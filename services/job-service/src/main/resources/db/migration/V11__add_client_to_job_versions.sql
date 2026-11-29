-- job_versions did not exist yet when V10 added jobs.client, so every
-- version snapshot (JobMapper.snapshotVersion) silently dropped it. Mirror
-- the same flat-column pattern already used for the job's other snapshotted
-- descriptive fields (see V6/V8) so a version's client at the time of that
-- edit is recoverable.
ALTER TABLE job_versions ADD COLUMN client VARCHAR(200);
