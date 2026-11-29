package com.handigital.talenthiring.documentservice.dto;

import com.handigital.talenthiring.documentservice.model.DocumentType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class DocumentUploadRequest {

    @NotBlank
    @Size(max = 50)
    private String ownerType;

    @NotBlank
    @Size(max = 100)
    private String ownerId;

    @NotNull
    private DocumentType documentType;

    @NotBlank
    @Size(max = 255)
    private String originalFilename;

    @NotBlank
    @Size(max = 100)
    private String contentType;

    private String data; // Base64 encoded file data (optional for JSON requests)

    private String uploadedBy;

    public DocumentUploadRequest() {
    }

    public DocumentUploadRequest(
            String ownerType,
            String ownerId,
            DocumentType documentType,
            String originalFilename,
            String contentType
    ) {
        this.ownerType = ownerType;
        this.ownerId = ownerId;
        this.documentType = documentType;
        this.originalFilename = originalFilename;
        this.contentType = contentType;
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

    public DocumentType getDocumentType() {
        return documentType;
    }

    public void setDocumentType(DocumentType documentType) {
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
