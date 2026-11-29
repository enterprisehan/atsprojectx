-- Migration V3: Create structured interview feedback and scorecard table.
--
-- Stores structured evaluations (ratings 1-5, strengths, weaknesses, comments,
-- and hiring recommendation) for interviews.
-- Exactly one scorecard per interview per tenant.
CREATE TABLE interview_feedback (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    interview_id UUID NOT NULL,
    application_id UUID NOT NULL,
    candidate_id INTEGER NOT NULL,
    creator_user_id INTEGER NOT NULL,
    updated_by_user_id INTEGER,

    technical_rating INTEGER NOT NULL,
    domain_rating INTEGER NOT NULL,
    communication_rating INTEGER NOT NULL,

    strengths TEXT,
    weaknesses TEXT,
    comments TEXT,

    recommendation VARCHAR(20) NOT NULL,

    status_synchronized BOOLEAN,
    sync_status VARCHAR(32),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_interview_feedback_interview
        FOREIGN KEY (interview_id)
        REFERENCES interviews (id),

    CONSTRAINT uq_interview_feedback_tenant_interview
        UNIQUE (tenant_id, interview_id),

    CONSTRAINT ck_interview_feedback_technical_rating
        CHECK (technical_rating >= 1 AND technical_rating <= 5),

    CONSTRAINT ck_interview_feedback_domain_rating
        CHECK (domain_rating >= 1 AND domain_rating <= 5),

    CONSTRAINT ck_interview_feedback_communication_rating
        CHECK (communication_rating >= 1 AND communication_rating <= 5),

    CONSTRAINT ck_interview_feedback_recommendation
        CHECK (recommendation IN ('STRONG_HIRE', 'HIRE', 'NO_HIRE'))
);

CREATE INDEX ix_interview_feedback_tenant_application
    ON interview_feedback (tenant_id, application_id);

CREATE INDEX ix_interview_feedback_tenant_interview
    ON interview_feedback (tenant_id, interview_id);
