package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.exception.ApplicationAccessDeniedException;
import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Pins the client to application-service's real contract:
 * GET /api/v1/applications/{id} → { status, message, data: ApplicationResponse }.
 */
class ApplicationServiceClientImplTest {

    private static final String BASE_URL = "http://application-service";
    private static final String BEARER = "Bearer caller-token";

    private MockRestServiceServer server;
    private ApplicationServiceClientImpl client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ApplicationServiceClientImpl(builder.build());
    }

    @Test
    void found_unwrapsEnvelopeAndForwardsCallerJwt() {
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/applications/" + applicationId))
                .andExpect(method(org.springframework.http.HttpMethod.GET))
                .andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess("""
                        {"status":"success","message":null,"data":{
                          "id":"%s","tenantId":"tenant-a","candidateId":501,"jobId":"%s",
                          "source":"portal","status":"L1_SCHEDULE","resumePresent":true,"duplicate":false
                        }}""".formatted(applicationId, jobId), MediaType.APPLICATION_JSON));

        Optional<ApplicationSummary> summary = client.findApplication(applicationId, BEARER);

        assertTrue(summary.isPresent());
        assertEquals(applicationId, summary.get().applicationId());
        assertEquals("tenant-a", summary.get().tenantId());
        assertEquals(Integer.valueOf(501), summary.get().candidateId());
        assertEquals(jobId, summary.get().jobId());
        server.verify();
    }

    @Test
    void notFound_returnsEmpty() {
        UUID applicationId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/applications/" + applicationId))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertTrue(client.findApplication(applicationId, BEARER).isEmpty());
    }

    @Test
    void forbidden_isReportedAsAccessDenied() {
        UUID applicationId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/applications/" + applicationId))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThrows(ApplicationAccessDeniedException.class, () -> client.findApplication(applicationId, BEARER));
    }

    @Test
    void serverError_isExternalServiceFailure() {
        UUID applicationId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/applications/" + applicationId))
                .andRespond(withServerError());

        assertThrows(ExternalServiceException.class, () -> client.findApplication(applicationId, BEARER));
    }

    @Test
    void unreachable_isExternalServiceFailure() {
        ApplicationServiceClientImpl unreachable =
                new ApplicationServiceClientImpl(RestClient.create("http://127.0.0.1:9"));

        assertThrows(ExternalServiceException.class,
                () -> unreachable.findApplication(UUID.randomUUID(), BEARER));
    }

    @Test
    void updateApplicationStatus_success() {
        UUID applicationId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/applications/" + applicationId + "/status"))
                .andExpect(method(org.springframework.http.HttpMethod.PATCH))
                .andExpect(header("Authorization", BEARER))
                .andRespond(withSuccess());

        assertDoesNotThrow(() -> client.updateApplicationStatus(applicationId, "l1.schedule", null, BEARER));
        server.verify();
    }

    @Test
    void updateApplicationStatus_forbidden() {
        UUID applicationId = UUID.randomUUID();
        server.expect(requestTo(BASE_URL + "/api/v1/applications/" + applicationId + "/status"))
                .andExpect(method(org.springframework.http.HttpMethod.PATCH))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThrows(ApplicationAccessDeniedException.class,
                () -> client.updateApplicationStatus(applicationId, "l1.schedule", null, BEARER));
    }
}
