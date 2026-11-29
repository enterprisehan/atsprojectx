package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Optional;
import java.util.UUID;

@Component
public class JobServiceClientImpl implements JobServiceClient {

    private final RestClient restClient;

    public JobServiceClientImpl(RestClient jobServiceRestClient) {
        this.restClient = jobServiceRestClient;
    }

    @Override
    public Optional<JobSummary> findJob(UUID jobId, String authorization) {
        try {
            // Unlike application-service, job-service returns this body without an envelope.
            return Optional.ofNullable(restClient
                    .get()
                    .uri("/api/v1/jobs/{jobId}", jobId)
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(JobSummary.class));
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (status == 404 || status == 401 || status == 403) {
                return Optional.empty();
            }
            throw new ExternalServiceException(
                    "job-service returned HTTP " + status + " while resolving jobId " + jobId, exception);
        } catch (Exception exception) {
            throw new ExternalServiceException(
                    "job-service is unavailable while resolving jobId " + jobId, exception);
        }
    }
}
