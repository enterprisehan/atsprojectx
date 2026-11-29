package com.handigital.talenthiring.applicationservice.client;

import com.handigital.talenthiring.applicationservice.exception.ExternalServiceException;
import com.handigital.talenthiring.applicationservice.security.ServiceTokenIssuer;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Optional;
import java.util.UUID;

@Component
public class JobServiceClientImpl implements JobServiceClient {

    public static final String CANDIDATE_VIEW_PATH = "/internal/v1/jobs/{jobId}/candidate-view";

    private final RestClient restClient;
    private final ServiceTokenIssuer tokenIssuer;

    public JobServiceClientImpl(RestClient jobServiceRestClient, ServiceTokenIssuer tokenIssuer) {
        this.restClient = jobServiceRestClient;
        this.tokenIssuer = tokenIssuer;
    }

    @Override
    public Optional<JobSummary> findJob(UUID jobId, String authorization) {
        try {
            JobSummary summary = restClient
                    .get()
                    .uri("/api/v1/jobs/{jobId}", jobId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(JobSummary.class);
            return Optional.ofNullable(summary);
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return Optional.empty();
            }
            throw new ExternalServiceException(
                    "job-service returned HTTP " + exception.getStatusCode().value()
                            + " while validating jobId " + jobId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "job-service is unavailable while validating jobId " + jobId, exception);
        }
    }

    @Override
    public Optional<JobSummary> findCandidateJobView(UUID jobId, String tenantId, UUID applicationId) {
        try {
            JobSummary summary = restClient
                    .get()
                    .uri(CANDIDATE_VIEW_PATH, jobId)
                    .header(HttpHeaders.AUTHORIZATION,
                            "Bearer " + tokenIssuer.issueJobCandidateViewToken(tenantId, applicationId))
                    .retrieve()
                    .body(JobSummary.class);
            return Optional.ofNullable(summary);
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return Optional.empty();
            }
            throw new ExternalServiceException(
                    "job-service returned HTTP " + exception.getStatusCode().value()
                            + " for the candidate view of jobId " + jobId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "job-service is unavailable for the candidate view of jobId " + jobId, exception);
        }
    }
}
