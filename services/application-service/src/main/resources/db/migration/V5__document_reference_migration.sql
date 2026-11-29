CREATE TABLE documents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id VARCHAR(100) NOT NULL,
    owner_type VARCHAR(50) NOT NULL,
    owner_id VARCHAR(100) NOT NULL,
    document_type VARCHAR(50) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    storage_key VARCHAR(500) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    file_size BIGINT NOT NULL,
    checksum VARCHAR(64),
    uploaded_by VARCHAR(100),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_documents_tenant_id
    ON documents (tenant_id);

CREATE INDEX idx_documents_tenant_owner
    ON documents (tenant_id, owner_type, owner_id);

CREATE INDEX idx_documents_tenant_doc_type
    ON documents (tenant_id, document_type);

ALTER TABLE applications
    ADD COLUMN resume_document_id UUID;

-- Migrate existing binary resume data if present to preserve data integrity
DO $$
DECLARE
    rec RECORD;
    new_doc_id UUID;
    doc_storage_key VARCHAR(500);
BEGIN
    FOR rec IN SELECT id, tenant_id, resume FROM applications WHERE resume IS NOT NULL LOOP
        new_doc_id := gen_random_uuid();
        doc_storage_key := 'tenants/' || rec.tenant_id || '/applications/' || rec.id || '/documents/' || new_doc_id || '.bin';

        INSERT INTO documents (
            id,
            tenant_id,
            owner_type,
            owner_id,
            document_type,
            original_filename,
            storage_key,
            content_type,
            file_size,
            created_at,
            updated_at
        ) VALUES (
            new_doc_id,
            rec.tenant_id,
            'APPLICATION',
            rec.id::text,
            'RESUME',
            'migrated_resume.bin',
            doc_storage_key,
            'application/octet-stream',
            octet_length(rec.resume),
            CURRENT_TIMESTAMP,
            CURRENT_TIMESTAMP
        );

        UPDATE applications
        SET resume_document_id = new_doc_id,
            resume_present = TRUE
        WHERE id = rec.id;
    END LOOP;
END $$;

CREATE INDEX idx_applications_tenant_resume_doc
    ON applications (tenant_id, resume_document_id);

ALTER TABLE applications
    ADD CONSTRAINT fk_applications_resume_document
        FOREIGN KEY (resume_document_id)
        REFERENCES documents (id)
        ON DELETE SET NULL;

ALTER TABLE applications
    DROP COLUMN IF EXISTS resume;
