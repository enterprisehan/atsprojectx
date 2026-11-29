-- Create job_distributions table to support job posting distribution channels (HAN_CAREERS, LINKEDIN, etc.)
CREATE TABLE IF NOT EXISTS job_distributions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id VARCHAR(100) NOT NULL,
    job_id UUID NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    channel VARCHAR(50) NOT NULL,
    status VARCHAR(50) NOT NULL DEFAULT 'NOT_DISTRIBUTED',
    external_url VARCHAR(500),
    published_at TIMESTAMP WITH TIME ZONE,
    updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_job_distributions_tenant_job_channel UNIQUE (tenant_id, job_id, channel)
);

CREATE INDEX IF NOT EXISTS ix_job_distributions_job_id
    ON job_distributions (tenant_id, job_id);
