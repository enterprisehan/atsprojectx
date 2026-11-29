-- Document extraction cleanup (see services/document-service). document-service
-- now owns the "documents" table exclusively, in its own database
-- (document_db) — this service's own copy (created by V5, back when the
-- document subsystem still ran inside this service) is dropped here.
--
-- fk_applications_resume_document was a same-database FK from applications
-- to this local documents table. It must go first: applications.resume_document_id
-- is now a plain scalar reference to a row in a DIFFERENT service's database
-- (document-service), exactly like candidateId/jobId already are — no
-- cross-service FK is possible or desired here.
ALTER TABLE applications
    DROP CONSTRAINT IF EXISTS fk_applications_resume_document;

DROP TABLE IF EXISTS documents;
