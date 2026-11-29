CREATE TABLE applications (
                              id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                              candidate_id INTEGER NOT NULL,
                              job_id UUID NOT NULL,

                              source VARCHAR(50),
                              status VARCHAR(50) NOT NULL DEFAULT 'APPLIED',

                              resume TEXT,
                              resume_present BOOLEAN NOT NULL DEFAULT FALSE,

                              answers JSONB,
                              ai_screening_result JSONB,
                              logistics JSONB,

                              logistics_submitted_at TIMESTAMP WITH TIME ZONE,
                              jd_confirmed_at TIMESTAMP WITH TIME ZONE,

                              is_duplicate BOOLEAN NOT NULL DEFAULT FALSE,

                              created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
                              updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

                              CONSTRAINT uk_application_candidate_job
                                  UNIQUE (candidate_id, job_id)
);

CREATE INDEX idx_applications_candidate_id
    ON applications(candidate_id);

CREATE INDEX idx_applications_job_id
    ON applications(job_id);

CREATE INDEX idx_applications_status
    ON applications(status);