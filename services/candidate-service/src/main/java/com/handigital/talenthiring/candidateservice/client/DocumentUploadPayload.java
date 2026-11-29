package com.handigital.talenthiring.candidateservice.client;

/**
 * The JSON body candidate-service sends to document-service's
 * {@code POST /api/v1/documents}. Mirrors document-service's own
 * {@code DocumentUploadRequest} wire shape, kept as a separate class so
 * candidate-service never depends on document-service's actual Java types.
 * Mirrors application-service's own {@code DocumentUploadPayload}.
 */
public class DocumentUploadPayload {

    private String ownerType;
    private String ownerId;
    private String documentType;
    private String originalFilename;
    private String contentType;
    private String data;

    public DocumentUploadPayload() {
    }

    public DocumentUploadPayload(String ownerType, String ownerId, String documentType,
                                  String originalFilename, String contentType, String data) {
        this.ownerType = ownerType;
        this.ownerId = ownerId;
        this.documentType = documentType;
        this.originalFilename = originalFilename;
        this.contentType = contentType;
        this.data = data;
    }

    public String getOwnerType() {
        return ownerType;
    }

    public void setOwnerType(String ownerType) {
        this.ownerType = ownerType;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public String getDocumentType() {
        return documentType;
    }

    public void setDocumentType(String documentType) {
        this.documentType = documentType;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public void setOriginalFilename(String originalFilename) {
        this.originalFilename = originalFilename;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public String getData() {
        return data;
    }

    public void setData(String data) {
        this.data = data;
    }
}
