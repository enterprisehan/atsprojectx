package com.handigital.talenthiring.applicationservice.client;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The minimal subset of document-service's {@code DocumentResponse} this
 * service needs. A separate, minimal DTO — application-service does not
 * depend on document-service's actual Java classes, only its wire contract.
 */
public record DocumentClientResponse(
        UUID documentId,
        String originalFilename,
        String contentType,
        Long fileSize,
        OffsetDateTime createdAt
) {
}
