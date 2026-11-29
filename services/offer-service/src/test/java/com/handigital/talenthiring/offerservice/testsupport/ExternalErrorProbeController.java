package com.handigital.talenthiring.offerservice.testsupport;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.ApplicationSummary;
import com.handigital.talenthiring.offerservice.exception.ExternalResourceNotFoundException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceAccessDeniedException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceAuthenticationException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceUnavailableException;
import com.handigital.talenthiring.offerservice.exception.ExternalTenantMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidExternalResponseException;
import com.handigital.talenthiring.offerservice.security.AuthenticatedUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Test-only endpoints (src/test, never packaged): one throws each external
 * exception — carrying an internal URL in its message and cause — so the
 * tests can prove GlobalExceptionHandler never leaks them; the other calls
 * the real Spring-wired ApplicationServiceClient (base URL 127.0.0.1:9 under
 * TestDatabaseIsolation).
 */
@RestController
public class ExternalErrorProbeController {

    public static final String THROW_PATH = "/api/v1/offers/_external-probe/throw/{kind}";
    public static final String APPLICATION_PATH = "/api/v1/offers/_external-probe/application/{applicationId}";
    public static final String INTERNAL_DETAIL = "http://internal-host.local:8084/api/v1/applications/secret";

    private final ApplicationServiceClient applicationServiceClient;

    public ExternalErrorProbeController(ApplicationServiceClient applicationServiceClient) {
        this.applicationServiceClient = applicationServiceClient;
    }

    @GetMapping(THROW_PATH)
    public void throwExternal(@PathVariable String kind) {
        RuntimeException cause = new IllegalStateException("I/O error on GET " + INTERNAL_DETAIL);
        String service = "application-service";
        throw switch (kind) {
            case "not-found" -> new ExternalResourceNotFoundException(service, "Application", "123", cause);
            case "unauthorized" -> new ExternalServiceAuthenticationException(service, INTERNAL_DETAIL, cause);
            case "forbidden" -> new ExternalServiceAccessDeniedException(service, INTERNAL_DETAIL, cause);
            case "tenant-mismatch" -> new ExternalTenantMismatchException(service, "Application", INTERNAL_DETAIL);
            case "unavailable" -> new ExternalServiceUnavailableException(service, INTERNAL_DETAIL, cause);
            case "invalid" -> new InvalidExternalResponseException(service, INTERNAL_DETAIL, cause);
            default -> new IllegalArgumentException(kind);
        };
    }

    @GetMapping(APPLICATION_PATH)
    public ApplicationSummary application(@PathVariable UUID applicationId,
                                          @AuthenticationPrincipal AuthenticatedUser user) {
        return applicationServiceClient.getApplication(applicationId, user.tenantId());
    }
}
