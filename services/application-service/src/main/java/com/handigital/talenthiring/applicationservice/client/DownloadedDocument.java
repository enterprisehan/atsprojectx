package com.handigital.talenthiring.applicationservice.client;

/** The result of downloading a document's bytes from document-service. */
public record DownloadedDocument(
        byte[] content,
        String originalFilename,
        String contentType,
        long fileSize
) {
}
