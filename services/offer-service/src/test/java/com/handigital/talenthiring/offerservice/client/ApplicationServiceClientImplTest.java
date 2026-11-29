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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
 * Pins the client to application-service's real contract:
 * GET /api/v1/applications/{id} → { status, message, data: ApplicationResponse }.
 * All HTTP goes to MockRestServiceServer — nothing leaves the JVM.
 */
class ApplicationServiceClientImplTest {

    private static final String BASE_URL = "http://application-service.test";
    private static final String TENANT = "tenant-a";

    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    private MockRestServiceServer server;
    private ApplicationServiceClientImpl client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new ApplicationServiceClientImpl(builder.build(), new CurrentRequestTokenResolver());
        CallerRequest.withAccessCookie(CallerRequest.CALLER_TOKEN);
    }

    @AfterEach
    void tearDown() {
        CallerRequest.clear();
    }

    private String url() {
        return BASE_URL + "/api/v1/applications/" + applicationId;
    }

    private String body(String tenantId) {
        // Shape of application-service's ApiResponse<ApplicationResponse>, extra fields included.
        return """
                {"status":"success","message":null,"data":{
                  "id":"%s","tenantId":"%s","candidateId":501,"jobId":"%s",
                  "source":"portal","status":"OFFER_PENDING","resumeDocumentId":null,"resumePresent":true,
                  "answers":null,"aiScreeningResult":null,"logistics":null,"logisticsSubmittedAt":null,
                  "jdConfirmedAt":null,"duplicate":false,
                  "createdAt":"2026-10-01T10:00:00+05:30","updatedAt":"2026-10-02T10:00:00+05:30"
                }}""".formatted(applicationId, tenantId, jobId);
    }

    @Test
    void found_unwrapsEnvelope_andTenantMatchSucceeds() {
        server.expect(requestTo(url()))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(body(TENANT), MediaType.APPLICATION_JSON));

        ApplicationSummary summary = client.getApplication(applicationId, TENANT);

        assertEquals(applicationId, summary.applicationId());
        assertEquals(TENANT, summary.tenantId());
        assertEquals(Integer.valueOf(501), summary.candidateId());
        assertEquals(jobId, summary.jobId());
        assertEquals("OFFER_PENDING", summary.status());
        server.verify();
    }

    @Test
    void forwardsCallerAccessCookieAsBearer() {
        server.expect(requestTo(url()))
                .andExpect(header(HttpHeaders.AUTHORIZATION, CallerRequest.CALLER_BEARER))
                .andRespond(withSuccess(body(TENANT), MediaType.APPLICATION_JSON));

        client.getApplication(applicationId, TENANT);

        server.verify();
    }

    @Test
    void forwardsCallerAuthorizationHeaderUnchanged() {
        CallerRequest.withAuthorizationHeader("Bearer header-access-jwt");
        server.expect(requestTo(url()))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer header-access-jwt"))
                .andRespond(withSuccess(body(TENANT), MediaType.APPLICATION_JSON));

        client.getApplication(applicationId, TENANT);

        server.verify();
    }

    @Test
    void noCallerToken_sendsNoAuthorizationHeader() {
        CallerRequest.withoutToken();
        server.expect(requestTo(url()))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThrows(ExternalServiceAuthenticationException.class, () -> client.getApplication(applicationId, TENANT));
        server.verify();
    }

    @Test
    void noRequestBoundToThread_sendsNoAuthorizationHeader() {
        CallerRequest.clear();
        server.expect(requestTo(url()))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThrows(ExternalServiceAuthenticationException.class, () -> client.getApplication(applicationId, TENANT));
        server.verify();
    }

    @Test
    void tenantMismatch_failsAndReturnsNoData() {
        server.expect(requestTo(url())).andRespond(withSuccess(body("tenant-b"), MediaType.APPLICATION_JSON));

        ExternalTenantMismatchException exception = assertThrows(ExternalTenantMismatchException.class,
                () -> client.getApplication(applicationId, TENANT));
        assertEquals("application-service", exception.getServiceName());
    }

    @Test
    void notFound_isResourceNotFound() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.NOT_FOUND));

        ExternalResourceNotFoundException exception = assertThrows(ExternalResourceNotFoundException.class,
                () -> client.getApplication(applicationId, TENANT));
        assertEquals("Application", exception.getResourceType());
        assertEquals(applicationId, exception.getResourceId());
    }

    @Test
    void unauthorized_isAuthenticationFailure() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThrows(ExternalServiceAuthenticationException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void forbidden_isAccessDenied() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThrows(ExternalServiceAccessDeniedException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void serverError_isServiceUnavailable() {
        server.expect(requestTo(url())).andRespond(withServerError());

        assertThrows(ExternalServiceUnavailableException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void badGateway_isServiceUnavailable() {
        server.expect(requestTo(url())).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThrows(ExternalServiceUnavailableException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void unparseableJson_isInvalidResponse() {
        server.expect(requestTo(url())).andRespond(withSuccess("{not json", MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void nonJsonContentType_isInvalidResponse() {
        server.expect(requestTo(url())).andRespond(withSuccess("<html>gateway</html>", MediaType.TEXT_HTML));

        assertThrows(InvalidExternalResponseException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"success\",\"message\":null,\"data\":null}",
            "{\"status\":\"success\"}",
            "{}"
    })
    void missingEnvelopeData_isInvalidResponse(String json) {
        server.expect(requestTo(url())).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void missingRequiredField_isInvalidResponse() {
        String withoutJob = """
                {"status":"success","data":{"id":"%s","tenantId":"%s","candidateId":501}}"""
                .formatted(applicationId, TENANT);
        server.expect(requestTo(url())).andRespond(withSuccess(withoutJob, MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void missingTenant_isInvalidResponse_notATenantMatch() {
        String withoutTenant = """
                {"status":"success","data":{"id":"%s","candidateId":501,"jobId":"%s"}}"""
                .formatted(applicationId, jobId);
        server.expect(requestTo(url())).andRespond(withSuccess(withoutTenant, MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void responseForADifferentApplication_isInvalidResponse() {
        String other = body(TENANT).replace(applicationId.toString(), UUID.randomUUID().toString());
        server.expect(requestTo(url())).andRespond(withSuccess(other, MediaType.APPLICATION_JSON));

        assertThrows(InvalidExternalResponseException.class, () -> client.getApplication(applicationId, TENANT));
    }

    @Test
    void blankCallerTenant_isRejectedBeforeAnyCall() {
        assertThrows(IllegalArgumentException.class, () -> client.getApplication(applicationId, " "));
        assertThrows(IllegalArgumentException.class, () -> client.getApplication(applicationId, null));
        server.verify();
    }
}
