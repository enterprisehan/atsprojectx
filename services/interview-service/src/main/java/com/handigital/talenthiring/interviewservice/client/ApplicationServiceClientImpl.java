package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.exception.ApplicationAccessDeniedException;
import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Optional;
import java.util.UUID;

@Component
public class ApplicationServiceClientImpl implements ApplicationServiceClient {

    private final RestClient restClient;

    public ApplicationServiceClientImpl(RestClient applicationServiceRestClient) {
        this.restClient = applicationServiceRestClient;
    }

    // application-service wraps responses in { status, message, data }.
    private record ApplicationEnvelope(ApplicationSummary data) {
    }

    @Override
    public Optional<ApplicationSummary> findApplication(UUID applicationId, String authorization) {
        try {
            ApplicationEnvelope envelope = restClient
                    .get()
                    .uri("/api/v1/applications/{applicationId}", applicationId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(ApplicationEnvelope.class);
            return Optional.ofNullable(envelope).map(ApplicationEnvelope::data);
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status == 404) {
                return Optional.empty();
            }
            if (status == 403) {
                throw new ApplicationAccessDeniedException(
                        "You do not have permission to view application " + applicationId + ".");
            }
            throw new ExternalServiceException(
                    "application-service returned HTTP " + status
                            + " while resolving applicationId " + applicationId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "application-service is unavailable while resolving applicationId " + applicationId, exception);
        }
    }

    @Override
    public void updateApplicationStatus(UUID applicationId, String action, String reason, String authorization) {
        try {
            java.util.Map<String, Object> body = new java.util.HashMap<>();
            if (action != null) {
                body.put("action", action);
            }
            if (reason != null) {
                body.put("reason", reason);
            }
            restClient
                    .patch()
                    .uri("/api/v1/applications/{applicationId}/status", applicationId)
                    .header("Authorization", authorization)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status == 403) {
                throw new ApplicationAccessDeniedException(
                        "You do not have permission to update status for application " + applicationId + ".");
            }
            throw new ExternalServiceException(
                    "application-service returned HTTP " + status
                            + " while updating status for applicationId " + applicationId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "application-service is unavailable while updating status for applicationId " + applicationId, exception);
        }
    }
}
