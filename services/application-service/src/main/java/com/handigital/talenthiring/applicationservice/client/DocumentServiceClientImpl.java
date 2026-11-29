package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.document.exception.DocumentNotFoundException;
import com.handigital.talenthiring.applicationservice.exception.ExternalServiceException;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Base64;
import java.util.UUID;

@Component
public class DocumentServiceClientImpl implements DocumentServiceClient {

    private final RestClient restClient;

    public DocumentServiceClientImpl(RestClient documentServiceRestClient) {
        this.restClient = documentServiceRestClient;
    }

    @Override
    public DocumentClientResponse uploadDocument(String ownerType, String ownerId, String documentType,
                                                  String originalFilename, String contentType,
                                                  byte[] content, String authorization) {
        DocumentUploadPayload payload = new DocumentUploadPayload(
                ownerType, ownerId, documentType, originalFilename, contentType,
                Base64.getEncoder().encodeToString(content));

        try {
            return restClient
                    .post()
                    .uri("/api/v1/documents")
                    .header("Authorization", authorization)
                    .body(payload)
                    .retrieve()
                    .body(DocumentClientResponse.class);
        } catch (RestClientResponseException exception) {
            throw new ExternalServiceException(
                    "document-service returned HTTP " + exception.getStatusCode().value()
                            + " while uploading a document", exception);
        } catch (Exception exception) {
            throw new ExternalServiceException("document-service is unavailable while uploading a document", exception);
        }
    }

    @Override
    public boolean validateDocumentBelongsToTenant(UUID documentId, String authorization) {
        try {
            restClient
                    .get()
                    .uri("/api/v1/documents/{id}", documentId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(DocumentClientResponse.class);
            return true;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return false;
            }
            throw new ExternalServiceException(
                    "document-service returned HTTP " + exception.getStatusCode().value()
                            + " while validating documentId " + documentId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "document-service is unavailable while validating documentId " + documentId, exception);
        }
    }

    @Override
    public void deleteDocument(UUID documentId, String authorization) {
        try {
            restClient
                    .delete()
                    .uri("/api/v1/documents/{id}", documentId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException exception) {
            throw new ExternalServiceException(
                    "document-service returned HTTP " + exception.getStatusCode().value()
                            + " while deleting documentId " + documentId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "document-service is unavailable while deleting documentId " + documentId, exception);
        }
    }

    @Override
    public DownloadedDocument downloadDocument(UUID documentId, String authorization) {
        try {
            DocumentClientResponse metadata = restClient
                    .get()
                    .uri("/api/v1/documents/{id}", documentId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(DocumentClientResponse.class);

            ResponseEntity<byte[]> contentResponse = restClient
                    .get()
                    .uri("/api/v1/documents/{id}/download", documentId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .toEntity(byte[].class);

            byte[] body = contentResponse.getBody();
            if (metadata == null || body == null) {
                throw new ExternalServiceException("document-service returned an empty response for documentId " + documentId);
            }

            return new DownloadedDocument(body, metadata.originalFilename(), metadata.contentType(), metadata.fileSize());
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                throw new DocumentNotFoundException("Document not found: " + documentId);
            }
            throw new ExternalServiceException(
                    "document-service returned HTTP " + exception.getStatusCode().value()
                            + " while downloading documentId " + documentId, exception);
        } catch (ExternalServiceException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "document-service is unavailable while downloading documentId " + documentId, exception);
        }
    }
}
