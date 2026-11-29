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

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Pins the client to candidate-service's real contract:
 * GET /api/v1/candidates/{id} → { status, message, data: CandidateResponse }.
 * All HTTP goes to MockRestServiceServer — nothing leaves the JVM.
 */
class CandidateServiceClientImplTest {

    private static final String BASE_URL = "http://candidate-service.test";
    private static final String TENANT = "tenant-a";
    private static final int CANDIDATE_ID = 501;
    private static final String URL = BASE_URL + "/api/v1/candidates/" + CANDIDATE_ID;

    private MockRestServiceServer server;
    private CandidateServiceClientImpl client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new CandidateServiceClientImpl(builder.build(), new CurrentRequestTokenResolver());
        CallerRequest.withAccessCookie(CallerRequest.CALLER_TOKEN);
    }

    @AfterEach
    void tearDown() {
        CallerRequest.clear();
    }

    private static String body(int id, String tenantId, String name) {
        // Shape of candidate-service's ApiResponse<CandidateResponse>, extra fields included.
        String nameJson = name == null ? "null" : "\"" + name + "\"";
        return """
                {"status":"success","message":null,"data":{
                  "id":%d,"name":%s,"mobile":"9000000000","email":"asha@example.com",
                  "firstName":"Asha","lastName":"Candidate","linkedin":null,"recruiter":"riya",
                  "currentCtc":"12","expectedCtc":"18","resumePresent":true,"tenantId":"%s"
                }}""".formatted(id, nameJson, tenantId);
    }

    @Test
    void found_unwrapsEnvelope_andTenantMatchSucceeds() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(body(CANDIDATE_ID, TENANT, "Asha Candidate"), MediaType.APPLICATION_JSON));

        CandidateSummary summary = client.getCandidate(CANDIDATE_ID, TENANT);

        assertEquals(Integer.valueOf(CANDIDATE_ID), summary.candidateId());
        assertEquals(TENANT, summary.tenantId());
        assertEquals("Asha Candidate", summary.name());
        server.verify();
    }

    @Test
    void forwardsCallerJwt() {
        server.expect(requestTo(URL))
                .andExpect(header(HttpHeaders.AUTHORIZATION, CallerRequest.CALLER_BEARER))
                .andRespond(withSuccess(body(CANDIDATE_ID, TENANT, "Asha Candidate"), MediaType.APPLICATION_JSON));

        client.getCandidate(CANDIDATE_ID, TENANT);

        server.verify();
    }

    @Test
    void noCallerToken_sendsNoAuthorizationHeader() {
        CallerRequest.withoutToken();
        server.expect(requestTo(URL))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThrows(ExternalServiceAuthenticationException.class, () -> client.getCandidate(CANDIDATE_ID, TENANT));
        server.verify();
    }

    @Test
    void tenantMismatch_failsAndReturnsNoData() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess(body(CANDIDATE_ID, "tenant-b", "Asha Candidate"), MediaType.APPLICATION_JSON));

        ExternalTenantMismatchException exception = assertThrows(ExternalTenantMismatchException.class,
                () -> client.getCandidate(CANDIDATE_ID, TENANT));
        assertEquals("candidate-service", exception.getServiceName());
    }

    @Test
    void notFound_isResourceNotFound() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        ExternalResourceNotFoundException exception = assertThrows(ExternalResourceNotFoundException.class,
                () -> client.getCandidate(CANDIDATE_ID, TENANT));
        assertEquals("Candidate", exception.getResourceType());
        assertEquals(CANDIDATE_ID, exception.getResourceId());
    }

    @Test
    void unauthorized_isAuthenticationFailure() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThrows(ExternalServiceAuthenticationException.class, () -> client.getCandidate(CANDIDATE_ID, TENANT));
    }

    @Test
    void forbidden_isAccessDenied() {
        // candidate-service also answers 403 when its X-Tenant-ID check fails.
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThrows(ExternalServiceAccessDeniedException.class, () -> client.getCandidate(CANDIDATE_ID, TENANT));
    }

    @Test
    void serverError_isServiceUnavailable() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertThrows(ExternalServiceUnavailableException.class, () -> client.getCandidate(CANDIDATE_ID, TENANT));
    }

    @Test
    void malformedJson_isInvalidResponse() {
        server.expect(requestTo(URL)).andRespond(withSuccess("[1,2,3]", MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getCandidate(CANDIDATE_ID, TENANT));
    }

    @Test
    void missingName_isInvalidResponse() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess(body(CANDIDATE_ID, TENANT, null), MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getCandidate(CANDIDATE_ID, TENANT));
    }

    @Test
    void responseForADifferentCandidate_isInvalidResponse() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess(body(999, TENANT, "Someone Else"), MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getCandidate(CANDIDATE_ID, TENANT));
    }
}
