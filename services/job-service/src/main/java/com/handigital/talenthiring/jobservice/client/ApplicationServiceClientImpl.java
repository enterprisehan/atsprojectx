package com.handigital.talenthiring.jobservice.client;

import com.handigital.talenthiring.jobservice.dto.ApiResponse;
import com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;

@Component
public class ApplicationServiceClientImpl implements ApplicationServiceClient {

    private static final ParameterizedTypeReference<ApiResponse<List<JobPipelineSummary>>> SUMMARY_LIST =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient restClient;

    public ApplicationServiceClientImpl(RestClient applicationServiceRestClient) {
        this.restClient = applicationServiceRestClient;
    }

    @Override
    public List<JobPipelineSummary> jobPipelineSummaries(String authorization) {
        ApiResponse<List<JobPipelineSummary>> response;
        try {
            response = restClient
                    .get()
                    .uri("/api/v1/applications/job-summary")
                    .header("Authorization", authorization)
                    .retrieve()
                    .body(SUMMARY_LIST);
        } catch (RestClientResponseException exception) {
            throw new DownstreamDataUnavailableException(
                    "application-service returned HTTP " + exception.getStatusCode().value()
                            + " for the job pipeline summary", exception);
        } catch (Exception exception) {
            throw new DownstreamDataUnavailableException(
                    "application-service is unavailable for the job pipeline summary", exception);
        }
        if (response == null || response.data() == null) {
            throw new DownstreamDataUnavailableException(
                    "application-service returned no data for the job pipeline summary");
        }
        return response.data();
    }
}
