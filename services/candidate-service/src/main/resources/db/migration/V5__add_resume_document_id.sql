-- File: services/candidate-service/src/main/resources/db/migration/V5__add_resume_document_id.sql
--
-- The Candidate entity has mapped a `resumeDocumentId` field (see
-- entity/Candidate.java) since before this migration existed, but no
-- migration ever actually created the column — ddl-auto is `validate`,
-- so the service could not start against a real database until this
-- ran. This migration only adds the column; it does not touch the
-- existing `resume` BYTEA column or its data (that stays untouched
-- until a separately verified, application-level migration uploads the
-- existing bytes to Document Service — see CandidateResumeMigrationService).

ALTER TABLE candidates
    ADD COLUMN IF NOT EXISTS resume_document_id UUID;
