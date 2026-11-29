package com.handigital.talenthiring.jobservice.client;

import java.util.UUID;

/**
 * Job-service's HTTP client to document-service — the only way this service
 * ever reaches a JD document's actual bytes. Job-service never stores JD
 * bytes itself and never touches document-service's database.
 *
 * Every method forwards the caller's own {@code Authorization} value, so
 * document-service authenticates/derives tenant from the same identity that
 * called job-service — never a service account. Mirrors the pattern already
 * established by candidate-service's/application-service's own
 * {@code DocumentServiceClient}.
 */
public interface DocumentServiceClient {

    DocumentClientResponse uploadDocument(String ownerId, String originalFilename, String contentType,
                                           byte[] content, String authorization);

    boolean validateDocumentBelongsToTenant(UUID documentId, String authorization);

    void deleteDocument(UUID documentId, String authorization);
}
