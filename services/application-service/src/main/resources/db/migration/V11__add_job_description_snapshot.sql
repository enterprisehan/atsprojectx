-- Captures the job description snapshot and attached JD document ID for display
-- on the public JD confirmation page (JdConfirmationController), which has no
-- staff JWT to perform a live job lookup.
ALTER TABLE applications
    ADD COLUMN job_description TEXT,
    ADD COLUMN jd_document_id UUID;
