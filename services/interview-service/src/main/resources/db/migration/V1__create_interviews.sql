-- Interview Service owns interview scheduling data. application_id,
-- candidate_id, job_id and creator_user_id are scalar references into other
-- services' databases — deliberately no foreign keys across services.
-- Application pipeline status stays with application-service.

CREATE TABLE interviews (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    application_id UUID NOT NULL,
    candidate_id INTEGER NOT NULL,
    job_id UUID NOT NULL,
    creator_user_id INTEGER NOT NULL,

    subject VARCHAR(255) NOT NULL,
    -- Free text, same shape as job-service's job_interview_round_configurations.round_name:
    -- rounds are configured per job, so they are not a fixed enum here.
    round VARCHAR(100) NOT NULL,
    mode VARCHAR(20) NOT NULL,

    scheduled_at TIMESTAMPTZ NOT NULL,
    end_at TIMESTAMPTZ NOT NULL,

    location VARCHAR(500),
    join_url VARCHAR(2048),
    instructions TEXT,

    status VARCHAR(20) NOT NULL,
    cancelled_at TIMESTAMPTZ,
    cancellation_reason TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_interviews_status CHECK (status IN ('SCHEDULED', 'CANCELLED')),
    CONSTRAINT ck_interviews_mode CHECK (mode IN ('ONLINE', 'OFFLINE')),
    CONSTRAINT ck_interviews_round_not_blank CHECK (TRIM(round) <> ''),
    CONSTRAINT ck_interviews_end_after_start CHECK (end_at > scheduled_at),
    -- Soft cancel: a cancelled interview always records when, and only a cancelled one does.
    CONSTRAINT ck_interviews_cancelled_at CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL))
);

-- (tenant_id, scheduled_at) also serves tenant-only lookups via its leading column.
CREATE INDEX ix_interviews_tenant_scheduled_at
    ON interviews (tenant_id, scheduled_at);

CREATE INDEX ix_interviews_tenant_application
    ON interviews (tenant_id, application_id);

CREATE INDEX ix_interviews_tenant_candidate
    ON interviews (tenant_id, candidate_id);

CREATE INDEX ix_interviews_tenant_job
    ON interviews (tenant_id, job_id);

CREATE INDEX ix_interviews_tenant_creator
    ON interviews (tenant_id, creator_user_id);

CREATE INDEX ix_interviews_tenant_status_scheduled_at
    ON interviews (tenant_id, status, scheduled_at);


-- Panel attendees. The frontend sends attendee emails; user_id is the
-- canonical auth-service identity once it has been resolved, so it is
-- nullable here and both are kept as scalar values (no FK to auth-service).
CREATE TABLE interview_attendees (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    interview_id UUID NOT NULL,

    user_id INTEGER,
    email VARCHAR(255) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    -- Same-service FK. No ON DELETE CASCADE: interviews are cancelled, not deleted.
    CONSTRAINT fk_interview_attendees_interview
        FOREIGN KEY (interview_id)
        REFERENCES interviews (id),

    CONSTRAINT uq_interview_attendees_interview_email
        UNIQUE (interview_id, email)
);

CREATE INDEX ix_interview_attendees_tenant_user
    ON interview_attendees (tenant_id, user_id);

CREATE INDEX ix_interview_attendees_tenant_email
    ON interview_attendees (tenant_id, email);
