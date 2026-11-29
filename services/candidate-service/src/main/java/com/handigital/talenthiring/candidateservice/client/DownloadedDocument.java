package com.handigital.talenthiring.candidateservice.client;

/**
 * Bytes plus the metadata needed to stream a downloaded document back to a
 * caller (filename, content type). Mirrors application-service's own
 * {@code DownloadedDocument}.
 */
public record DownloadedDocument(
        byte[] data,
        String originalFilename,
        String contentType,
        Long fileSize
) {
}
