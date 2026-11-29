-- Migration V13: durable resume upload to document-service (Phase B, F2).
--
-- Transactional outbox. A row is written in the SAME transaction that creates
-- the application, so the application and its pending resume commit — or roll
-- back — together, and no service token is ever minted for an application
-- that was not committed. A relay then reloads the committed application by
-- (id, tenant), mints a service token bound to it, and uploads the bytes to
-- document-service's POST /internal/v1/applications/{id}/resume, retrying
-- transient failures under bounded backoff (the provisioning outbox's
-- conventions, V10). document-service answers a retry of the same bytes with
-- the original document id, so a lost response is recovered, not duplicated.
--
-- SENSITIVE DATA: content holds the applicant's resume, temporarily.
--   * It is present only while the row is PENDING (ck_rau_outbox_content_lifecycle):
--     it is set to NULL in the same statement that marks the row DELIVERED or
--     FAILED, so a terminal row can never keep the bytes.
--   * A PENDING row older than the relay's max pending age is FAILED (EXPIRED)
--     and loses its bytes, so stale rows cannot keep resumes indefinitely.
--   * DELIVERED rows are deleted after the relay's delivered retention;
--     FAILED rows (no bytes) are kept for operators.
--   * Never logged; error codes are fixed text.
-- One row per application.

CREATE TABLE application_resume_upload_outbox (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,
    application_id UUID NOT NULL,

    original_filename VARCHAR(255) NOT NULL,
    content BYTEA,
    content_size INTEGER NOT NULL,
    content_sha256 VARCHAR(64) NOT NULL,

    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error_code VARCHAR(80),
    -- document-service's id for the stored resume, once DELIVERED.
    document_id UUID,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,

    CONSTRAINT ck_rau_outbox_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_rau_outbox_filename_not_blank CHECK (TRIM(original_filename) <> ''),
    CONSTRAINT ck_rau_outbox_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_rau_outbox_attempts CHECK (attempts >= 0),
    -- 10 MB: the resume limit application-service, candidate-service and document-service share.
    CONSTRAINT ck_rau_outbox_content_size CHECK (content_size BETWEEN 1 AND 10485760),
    CONSTRAINT ck_rau_outbox_content_matches_size
        CHECK (content IS NULL OR octet_length(content) = content_size),
    CONSTRAINT ck_rau_outbox_sha256 CHECK (content_sha256 ~ '^[0-9a-f]{64}$'),
    -- Bytes exist exactly while the row is PENDING.
    CONSTRAINT ck_rau_outbox_content_lifecycle CHECK ((status = 'PENDING') = (content IS NOT NULL)),
    CONSTRAINT ck_rau_outbox_delivered
        CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL AND document_id IS NOT NULL)),
    CONSTRAINT ck_rau_outbox_failed CHECK ((status = 'FAILED') = (failed_at IS NOT NULL)),

    -- Same-service FK only.
    CONSTRAINT fk_rau_outbox_application
        FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,

    CONSTRAINT uq_rau_outbox_application UNIQUE (application_id)
);

-- Relay selection: due PENDING rows, oldest first.
CREATE INDEX ix_rau_outbox_status_next_attempt
    ON application_resume_upload_outbox (status, next_attempt_at);

-- Expiry of stale PENDING rows and retention of DELIVERED rows.
CREATE INDEX ix_rau_outbox_status_created
    ON application_resume_upload_outbox (status, created_at);

-- Operator views are tenant scoped.
CREATE INDEX ix_rau_outbox_tenant_status
    ON application_resume_upload_outbox (tenant_id, status, updated_at);
