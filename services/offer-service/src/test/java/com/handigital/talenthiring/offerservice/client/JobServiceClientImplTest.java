package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.exception.ExternalResourceNotFoundException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceAccessDeniedException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceAuthenticationException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceUnavailableException;
import com.handigital.talenthiring.offerservice.exception.ExternalTenantMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidExternalResponseException;
import com.handigital.talenthiring.offerservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Pins the client to job-service's real contract:
 * GET /api/v1/jobs/{id} → JobResponse itself, with NO { status, message, data } envelope.
 * All HTTP goes to MockRestServiceServer — nothing leaves the JVM.
 */
class JobServiceClientImplTest {

    private static final String BASE_URL = "http://job-service.test";
    private static final String TENANT = "tenant-a";

    private final UUID jobId = UUID.randomUUID();

    private MockRestServiceServer server;
    private JobServiceClientImpl client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new JobServiceClientImpl(builder.build(), new CurrentRequestTokenResolver());
        CallerRequest.withAccessCookie(CallerRequest.CALLER_TOKEN);
    }

    @AfterEach
    void tearDown() {
        CallerRequest.clear();
    }

    private String url() {
        return BASE_URL + "/api/v1/jobs/" + jobId;
    }

    private String body(UUID id, String tenantId) {
        // Shape of job-service's bare JobResponse, extra fields included.
        return """
                {"id":"%s","tenantId":"%s","title":"Backend Engineer","description":"Build APIs",
                 "status":"OPEN","employmentType":"FULL_TIME","workMode":"HYBRID","location":"Chennai",
                 "minSalary":1200000.00,"maxSalary":2400000.00,"currency":"INR","numberOfPositions":2,
                 "requiredSkills":["Java"],"recruiters":[],"createdByUserId":9,
                 "createdAt":"2026-09-01T10:00:00+05:30","updatedAt":"2026-09-02T10:00:00+05:30"}"""
                .formatted(id, tenantId);
    }

    @Test
    void found_readsBareResponse_andTenantMatchSucceeds() {
        server.expect(requestTo(url()))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(body(jobId, TENANT), MediaType.APPLICATION_JSON));

        JobSummary summary = client.getJob(jobId, TENANT);

        assertEquals(jobId, summary.jobId());
        assertEquals(TENANT, summary.tenantId());
        assertEquals("Backend Engineer", summary.title());
        assertEquals("FULL_TIME", summary.employmentType());
        assertEquals("OPEN", summary.status());
        server.verify();
    }

    @Test
    void forwardsCallerJwt() {
        server.expect(requestTo(url()))
                .andExpect(header(HttpHeaders.AUTHORIZATION, CallerRequest.CALLER_BEARER))
                .andRespond(withSuccess(body(jobId, TENANT), MediaType.APPLICATION_JSON));

        client.getJob(jobId, TENANT);

        server.verify();
    }

    @Test
    void noCallerToken_sendsNoAuthorizationHeader() {
        CallerRequest.withoutToken();
        server.expect(requestTo(url()))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThrows(ExternalServiceAuthenticationException.class, () -> client.getJob(jobId, TENANT));
        server.verify();
    }

    @Test
    void tenantMismatch_failsAndReturnsNoData() {
        server.expect(requestTo(url())).andRespond(withSuccess(body(jobId, "tenant-b"), MediaType.APPLICATION_JSON));

        ExternalTenantMismatchException exception = assertThrows(ExternalTenantMismatchException.class,
                () -> client.getJob(jobId, TENANT));
        assertEquals("job-service", exception.getServiceName());
    }

    @Test
    void notFound_isResourceNotFound() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.NOT_FOUND));

        ExternalResourceNotFoundException exception = assertThrows(ExternalResourceNotFoundException.class,
                () -> client.getJob(jobId, TENANT));
        assertEquals("Job", exception.getResourceType());
        assertEquals(jobId, exception.getResourceId());
    }

    @Test
    void unauthorized_isAuthenticationFailure() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThrows(ExternalServiceAuthenticationException.class, () -> client.getJob(jobId, TENANT));
    }

    @Test
    void forbidden_isAccessDenied() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThrows(ExternalServiceAccessDeniedException.class, () -> client.getJob(jobId, TENANT));
    }

    @Test
    void serverError_isServiceUnavailable() {
        server.expect(requestTo(url())).andRespond(withServerError());

        assertThrows(ExternalServiceUnavailableException.class, () -> client.getJob(jobId, TENANT));
    }

    @Test
    void serviceUnavailableStatus_isServiceUnavailable() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThrows(ExternalServiceUnavailableException.class, () -> client.getJob(jobId, TENANT));
    }

    @Test
    void envelopedBody_isNotMistakenForAJob() {
        // If job-service ever wrapped this endpoint, the bare-shape read finds no id/tenant/title.
        String enveloped = "{\"status\":\"success\",\"message\":null,\"data\":" + body(jobId, TENANT) + "}";
        server.expect(requestTo(url())).andRespond(withSuccess(enveloped, MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getJob(jobId, TENANT));
    }

    @Test
    void malformedJson_isInvalidResponse() {
        server.expect(requestTo(url())).andRespond(withSuccess("{\"id\":", MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getJob(jobId, TENANT));
    }

    @Test
    void responseForADifferentJob_isInvalidResponse() {
        server.expect(requestTo(url()))
                .andRespond(withSuccess(body(UUID.randomUUID(), TENANT), MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getJob(jobId, TENANT));
    }
}
