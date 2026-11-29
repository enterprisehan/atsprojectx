package com.handigital.talenthiring.documentservice.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * Body of POST /internal/v1/applications/{applicationId}/resume. Only the
 * file itself: tenant, owner, document type, content type and uploader all
 * come from the verified service token or are fixed by the endpoint. Any other
 * property (tenantId, ownerType, ownerId, documentType, contentType,
 * uploadedBy, ...) is recorded here and the request is rejected, never
 * silently honoured.
 */
public class InternalResumeUploadRequest {

    @NotBlank
    @Size(max = 255)
    private String originalFilename;

    /** Standard (non-MIME) Base64. Size is checked before decoding, in DocumentServiceImpl. */
    @NotBlank
    private String data;

    private final Set<String> unexpectedProperties = new TreeSet<>();

    public String getOriginalFilename() {
        return originalFilename;
    }

    public void setOriginalFilename(String originalFilename) {
        this.originalFilename = originalFilename;
    }

    public String getData() {
        return data;
    }

    public void setData(String data) {
        this.data = data;
    }

    @JsonAnySetter
    public void unexpectedProperty(String name, Object ignoredValue) {
        unexpectedProperties.add(name);
    }

    public Set<String> unexpectedProperties() {
        return Collections.unmodifiableSet(unexpectedProperties);
    }

    @Override
    public String toString() {
        return "InternalResumeUploadRequest[filename and data redacted]";
    }
}
