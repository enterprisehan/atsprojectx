package com.handigital.talenthiring.applicationservice.client;

/**
 * The JSON body application-service sends to document-service's
 * {@code POST /api/v1/documents}. Mirrors document-service's own
 * {@code DocumentUploadRequest} wire shape (field-for-field), kept as a
 * separate class so application-service never depends on document-service's
 * actual Java types.
 */
public class DocumentUploadPayload {

    private String ownerType;
    private String ownerId;
    private String documentType;
    private String originalFilename;
    private String contentType;
    private String data;
    private String uploadedBy;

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

    public String getUploadedBy() {
        return uploadedBy;
    }

    public void setUploadedBy(String uploadedBy) {
        this.uploadedBy = uploadedBy;
    }
}
