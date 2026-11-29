package com.handigital.talenthiring.candidateservice.client;

import java.util.UUID;

/**
 * Candidate-service's HTTP client to document-service — the only way this
 * service ever reaches a resume's actual bytes. Candidate-service never
 * stores resume bytes itself for new uploads and never touches
 * document-service's database.
 *
 * Every method forwards the caller's own {@code Authorization} value, so
 * document-service authenticates/derives tenant from the same identity that
 * called candidate-service — never a service account. tenantId is never sent
 * explicitly; document-service's own JWT filter derives it. Mirrors the
 * pattern already established by application-service's
 * {@code DocumentServiceClient}.
 */
public interface DocumentServiceClient {

    DocumentClientResponse uploadDocument(String ownerId, String originalFilename, String contentType,
                                           byte[] content, String authorization);

    DownloadedDocument downloadDocument(UUID documentId, String authorization);

    void deleteDocument(UUID documentId, String authorization);
}
