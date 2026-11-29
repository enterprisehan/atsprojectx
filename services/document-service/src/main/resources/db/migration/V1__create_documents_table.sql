-- document-service owns this table exclusively. Previously part of
-- application-service's own database (application-service V5 migration);
-- extracted here with the same shape. ownerType/ownerId are plain scalars
-- (e.g. "APPLICATION"/<applicationId>) — no FK to any other service's table.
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
