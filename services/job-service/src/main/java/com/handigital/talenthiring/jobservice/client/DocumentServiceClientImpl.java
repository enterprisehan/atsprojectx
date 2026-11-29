package com.handigital.talenthiring.jobservice.client;

import com.handigital.talenthiring.jobservice.exception.ExternalServiceException;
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
    public DocumentClientResponse uploadDocument(String ownerId, String originalFilename, String contentType,
                                                  byte[] content, String authorization) {
        DocumentUploadPayload payload = new DocumentUploadPayload(
                "JOB", ownerId, "JOB_DESCRIPTION", originalFilename, contentType,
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
                            + " while uploading a JD document for job " + ownerId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "document-service is unavailable while uploading a JD document for job " + ownerId, exception);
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
}
