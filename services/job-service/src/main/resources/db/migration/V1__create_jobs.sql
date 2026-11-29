CREATE TABLE jobs (
    id UUID PRIMARY KEY,

    tenant_id VARCHAR(100) NOT NULL,

    title VARCHAR(200) NOT NULL,
    description TEXT NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT'
        CONSTRAINT ck_jobs_status
        CHECK (status IN ('DRAFT', 'PUBLISHED', 'PAUSED', 'CLOSED', 'CANCELLED')),

    employment_type VARCHAR(20) NOT NULL
        CONSTRAINT ck_jobs_employment_type
        CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'INTERNSHIP', 'TEMPORARY')),

    work_mode VARCHAR(20) NOT NULL
        CONSTRAINT ck_jobs_work_mode
        CHECK (work_mode IN ('ONSITE', 'REMOTE', 'HYBRID')),

    location VARCHAR(150),
    department VARCHAR(100),

    min_experience_years SMALLINT
        CONSTRAINT ck_jobs_min_experience_years CHECK (min_experience_years >= 0),
    max_experience_years SMALLINT
        CONSTRAINT ck_jobs_max_experience_years CHECK (max_experience_years >= 0),

    min_salary NUMERIC(12, 2)
        CONSTRAINT ck_jobs_min_salary CHECK (min_salary >= 0),
    max_salary NUMERIC(12, 2)
        CONSTRAINT ck_jobs_max_salary CHECK (max_salary >= 0),
    currency VARCHAR(3),

    education_requirement VARCHAR(150),

    owner_user_id INTEGER NOT NULL,
    created_by INTEGER NOT NULL,
    updated_by INTEGER,

    published_at TIMESTAMPTZ,
    closed_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_jobs_experience_range
        CHECK (min_experience_years IS NULL OR max_experience_years IS NULL OR max_experience_years >= min_experience_years),

    CONSTRAINT ck_jobs_salary_range
        CHECK (min_salary IS NULL OR max_salary IS NULL OR max_salary >= min_salary),

    CONSTRAINT ck_jobs_currency_required_with_salary
        CHECK ((min_salary IS NULL AND max_salary IS NULL) OR currency IS NOT NULL),

    CONSTRAINT ck_jobs_location_required_unless_remote
        CHECK (location IS NOT NULL OR work_mode = 'REMOTE')
);

CREATE INDEX ix_jobs_tenant_id
    ON jobs (tenant_id);

CREATE INDEX ix_jobs_tenant_status
    ON jobs (tenant_id, status);

CREATE INDEX ix_jobs_tenant_employment_type
    ON jobs (tenant_id, employment_type);

CREATE INDEX ix_jobs_tenant_work_mode
    ON jobs (tenant_id, work_mode);

CREATE INDEX ix_jobs_owner_user_id
    ON jobs (owner_user_id);
