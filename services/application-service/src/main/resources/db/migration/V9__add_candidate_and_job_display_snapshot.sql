-- The public, token-authenticated logistics and JD-confirmation endpoints
-- (LogisticsController/JdConfirmationController) have no staff JWT to
-- forward to candidate-service/job-service for a live name/title lookup —
-- there is no authenticated caller on those requests at all. Rather than
-- inventing a second, service-account-style auth path (explicitly out of
-- scope), a small display-only snapshot is captured once, at application
-- creation time, when a real staff JWT IS available (the same call already
-- made to validate candidateId/jobId). Nullable: existing rows before this
-- migration simply fall back to a generic label, exactly as they do today.
ALTER TABLE applications
    ADD COLUMN candidate_name VARCHAR(200),
    ADD COLUMN job_title VARCHAR(200);
