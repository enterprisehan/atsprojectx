package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Pins the client to job-service's real contract: GET /api/v1/jobs/{id} returns
 * JobResponse with no envelope. Only the caller's own token is ever sent.
 */
class JobServiceClientImplTest {

    private static final String BASE_URL = "http://job-service";
    private static final String BEARER = "Bearer caller-token";

    private MockRestServiceServer server;
    private JobServiceClientImpl client;
    private UUID jobId;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new JobServiceClientImpl(builder.build());
        jobId = UUID.randomUUID();
    }

    @Test
    void found_readsTheHiringManager_ignoresOtherFields_andForwardsTheCallersToken() {
        server.expect(requestTo(BASE_URL + "/api/v1/jobs/" + jobId))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess("""
                        {"id":"%s","tenantId":"tenant-a","title":"Engineer","hiringManagerUserId":40,
                         "minSalary":100,"requiredSkills":["java"]}""".formatted(jobId), MediaType.APPLICATION_JSON));

        Optional<JobSummary> job = client.findJob(jobId, BEARER);

        assertEquals(Optional.of(new JobSummary("tenant-a", 40)), job);
        server.verify();
    }

    @Test
    void notFoundOrRefused_isEmpty_soTheCallerIsNotAuthorized() {
        for (HttpStatus status : new HttpStatus[]{HttpStatus.NOT_FOUND, HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN}) {
            server.reset();
            server.expect(requestTo(BASE_URL + "/api/v1/jobs/" + jobId)).andRespond(withStatus(status));

            assertTrue(client.findJob(jobId, BEARER).isEmpty(), "HTTP " + status);
        }
    }

    @Test
    void serverError_throws() {
        server.expect(requestTo(BASE_URL + "/api/v1/jobs/" + jobId)).andRespond(withServerError());

        assertThrows(ExternalServiceException.class, () -> client.findJob(jobId, BEARER));
    }

    @Test
    void unreachable_throws() {
        server.expect(requestTo(BASE_URL + "/api/v1/jobs/" + jobId)).andRespond(withException(new IOException("refused")));

        assertThrows(ExternalServiceException.class, () -> client.findJob(jobId, BEARER));
    }

    @Test
    void malformedBody_throws() {
        server.expect(requestTo(BASE_URL + "/api/v1/jobs/" + jobId))
                .andRespond(withSuccess("not json", MediaType.APPLICATION_JSON));

        assertThrows(ExternalServiceException.class, () -> client.findJob(jobId, BEARER));
    }
}
