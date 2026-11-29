-- JD document handling: the Python reference stores the JD PDF as an inline
-- BYTEA blob (job_posts.jd_pdf/jd_pdf_present). Java deliberately redesigns
-- this as a plain scalar reference to a document owned by a document-storage
-- service (the same pattern already used by application-service's
-- Application.resume_document_id) rather than job-service owning binary JD
-- files itself. No FK: the referenced document may live in another service.
ALTER TABLE jobs ADD COLUMN jd_document_id UUID;
