package com.handigital.talenthiring.candidateservice.client;

import java.util.UUID;

/**
 * The minimal subset of document-service's {@code DocumentResponse} this
 * service needs. A separate, minimal DTO — candidate-service does not depend
 * on document-service's actual Java classes, only its wire contract. Mirrors
 * application-service's own {@code DocumentClientResponse}.
 */
public record DocumentClientResponse(
        UUID documentId,
        String originalFilename,
        String contentType,
        Long fileSize,
        String checksum
) {
}
