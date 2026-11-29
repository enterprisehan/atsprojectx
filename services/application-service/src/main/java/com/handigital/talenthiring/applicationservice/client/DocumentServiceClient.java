package com.handigital.talenthiring.applicationservice.client;

import java.util.UUID;

/**
 * Application-service's HTTP client to document-service — replaces the
 * internal {@code DocumentService} implementation that used to run in this
 * service's own process against its own database. Only the four operations
 * {@code ApplicationService} actually uses are exposed here (upload, validate,
 * delete, download) — not a generic pass-through of every document-service
 * endpoint.
 *
 * Every method forwards the caller's own {@code Authorization} value, so
 * document-service authenticates/derives tenant from the same identity that
 * called application-service — never a service account, and tenantId is
 * never sent explicitly, since document-service's own JWT filter derives it.
 */
public interface DocumentServiceClient {

    DocumentClientResponse uploadDocument(String ownerType, String ownerId, String documentType,
                                           String originalFilename, String contentType,
                                           byte[] content, String authorization);

    boolean validateDocumentBelongsToTenant(UUID documentId, String authorization);

    void deleteDocument(UUID documentId, String authorization);

    DownloadedDocument downloadDocument(UUID documentId, String authorization);
}
