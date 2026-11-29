package com.handigital.talenthiring.jobservice.client;

import java.util.UUID;

/**
 * The minimal subset of document-service's {@code DocumentResponse} this
 * service needs. Mirrors candidate-service's/application-service's own
 * {@code DocumentClientResponse} — a separate, minimal DTO, never a shared
 * dependency on document-service's actual Java types.
 */
public record DocumentClientResponse(
        UUID documentId,
        String originalFilename,
        String contentType,
        Long fileSize,
        String checksum
) {
}
