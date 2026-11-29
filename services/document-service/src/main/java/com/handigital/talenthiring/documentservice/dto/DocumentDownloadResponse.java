package com.handigital.talenthiring.documentservice.dto;

import com.handigital.talenthiring.documentservice.model.DocumentMetadata;

import java.io.InputStream;

public class DocumentDownloadResponse {

    private final DocumentMetadata metadata;
    private final InputStream inputStream;

    public DocumentDownloadResponse(DocumentMetadata metadata, InputStream inputStream) {
        this.metadata = metadata;
        this.inputStream = inputStream;
    }

    public DocumentMetadata getMetadata() {
        return metadata;
    }

    public InputStream getInputStream() {
        return inputStream;
    }

    public String getOriginalFilename() {
        return metadata.getOriginalFilename();
    }

    public String getContentType() {
        return metadata.getContentType();
    }

    public long getFileSize() {
        return metadata.getFileSize();
    }
}
