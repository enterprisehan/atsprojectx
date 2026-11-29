-- Offer Service owns offer data. application_id, candidate_id, job_id and
-- creator_user_id are scalar references into other services' databases —
-- deliberately no foreign keys across services. candidate_name, job_title and
-- created_by_name are snapshots taken when the offer is raised, so the offer
-- reads the same even if the source record later changes.
--
-- Lifecycle rules (which status may follow which, which *_at goes with which
-- status) live in the service layer, not here.

CREATE TABLE offers (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    application_id UUID NOT NULL,
    candidate_id INTEGER NOT NULL,
    job_id UUID NOT NULL,

    creator_user_id INTEGER NOT NULL,
    created_by_name VARCHAR(255),

    candidate_name VARCHAR(255) NOT NULL,
    job_title VARCHAR(255) NOT NULL,
    employment_type VARCHAR(20) NOT NULL,
    salary NUMERIC(15, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL,

    status VARCHAR(20) NOT NULL,
    expires_at TIMESTAMPTZ,
    accepted_at TIMESTAMPTZ,
    declined_at TIMESTAMPTZ,
    withdrawn_at TIMESTAMPTZ,

    -- Only the JWT ID of the candidate's public offer link, for revocation and
    -- replay protection. The token itself is never stored.
    public_token_jti VARCHAR(100),

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_offers_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'WITHDRAWN')),
    -- job-service's employment types plus FREELANCER (routes to the Freelancer Portal on hire).
    CONSTRAINT ck_offers_employment_type
        CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'INTERNSHIP', 'TEMPORARY', 'FREELANCER')),
    CONSTRAINT ck_offers_salary_not_negative CHECK (salary >= 0),
    -- ISO 4217 alphabetic code, e.g. INR, USD.
    CONSTRAINT ck_offers_currency_iso CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_offers_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_offers_candidate_name_not_blank CHECK (TRIM(candidate_name) <> ''),
    CONSTRAINT ck_offers_job_title_not_blank CHECK (TRIM(job_title) <> ''),
    CONSTRAINT ck_offers_created_by_name_not_blank
        CHECK (created_by_name IS NULL OR TRIM(created_by_name) <> ''),
    CONSTRAINT ck_offers_public_token_jti_not_blank
        CHECK (public_token_jti IS NULL OR TRIM(public_token_jti) <> ''),

    CONSTRAINT uq_offers_public_token_jti UNIQUE (public_token_jti)
);

-- (tenant_id, created_at) also serves tenant-only lookups via its leading column.
CREATE INDEX ix_offers_tenant_created_at
    ON offers (tenant_id, created_at);

CREATE INDEX ix_offers_tenant_application
    ON offers (tenant_id, application_id);

CREATE INDEX ix_offers_tenant_candidate
    ON offers (tenant_id, candidate_id);

CREATE INDEX ix_offers_tenant_job
    ON offers (tenant_id, job_id);

CREATE INDEX ix_offers_tenant_creator
    ON offers (tenant_id, creator_user_id);

CREATE INDEX ix_offers_tenant_status_created_at
    ON offers (tenant_id, status, created_at);
