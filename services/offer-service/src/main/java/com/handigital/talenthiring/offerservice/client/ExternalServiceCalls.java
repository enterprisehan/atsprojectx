package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.exception.ExternalResourceNotFoundException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceAccessDeniedException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceAuthenticationException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceException;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceUnavailableException;
import com.handigital.talenthiring.offerservice.exception.ExternalTenantMismatchException;
import com.handigital.talenthiring.offerservice.exception.InvalidExternalResponseException;
import com.handigital.talenthiring.offerservice.security.CurrentRequestTokenResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.function.Function;

/**
 * The single GET-and-translate path the three clients share: forwards the
 * caller's own JWT, maps every RestClient failure onto the offer-service
 * external exceptions, and refuses data from another tenant. Each client
 * still owns its endpoint, envelope and summary shape.
 */
final class ExternalServiceCalls {

    private final String serviceName;
    private final RestClient restClient;
    private final CurrentRequestTokenResolver tokenResolver;

    ExternalServiceCalls(String serviceName, RestClient restClient, CurrentRequestTokenResolver tokenResolver) {
        this.serviceName = serviceName;
        this.restClient = restClient;
        this.tokenResolver = tokenResolver;
    }

    /**
     * GETs {@code uriTemplate} and unwraps the body with {@code unwrap}, which
     * returns null when the body is not the expected shape.
     */
    <B, T> T get(String resourceType, Object resourceId, String uriTemplate, Class<B> bodyType,
                 Function<B, T> unwrap) {
        B body;
        try {
            RestClient.RequestHeadersSpec<?> request = restClient.get().uri(uriTemplate, resourceId);
            // The caller's own access token, exactly as the filter accepted it —
            // never a service account, never a refresh token. No token, no header:
            // the downstream service then answers 401 itself.
            tokenResolver.currentBearerToken()
                    .ifPresent(bearer -> request.header(HttpHeaders.AUTHORIZATION, bearer));
            body = request.retrieve().body(bodyType);
        } catch (RestClientResponseException exception) {
            throw translateStatus(exception, resourceType, resourceId);
        } catch (ResourceAccessException exception) {
            // Connection refused, DNS failure, connect/read timeout.
            throw new ExternalServiceUnavailableException(serviceName,
                    serviceName + " is unreachable while fetching " + resourceType + " " + resourceId, exception);
        } catch (RestClientException exception) {
            // 2xx with a body that could not be read as the expected JSON.
            throw new InvalidExternalResponseException(serviceName,
                    serviceName + " returned an unreadable body for " + resourceType + " " + resourceId, exception);
        }

        T result = body == null ? null : unwrap.apply(body);
        if (result == null) {
            throw new InvalidExternalResponseException(serviceName,
                    serviceName + " returned an empty or unexpected body for " + resourceType + " " + resourceId,
                    null);
        }
        return result;
    }

    /** Fails unless every field Offer Service relies on is present. */
    void requirePresent(String resourceType, Object resourceId, Object... fields) {
        for (Object field : fields) {
            if (field == null || (field instanceof String text && text.isBlank())) {
                throw new InvalidExternalResponseException(serviceName,
                        serviceName + " returned " + resourceType + " " + resourceId
                                + " without a required field", null);
            }
        }
    }

    /** The response must describe the resource that was asked for. */
    void requireSameId(String resourceType, Object requestedId, Object returnedId) {
        if (!requestedId.equals(returnedId)) {
            throw new InvalidExternalResponseException(serviceName,
                    serviceName + " returned " + resourceType + " " + returnedId + " when asked for " + requestedId,
                    null);
        }
    }

    /**
     * The downstream services already scope to the forwarded JWT's tenant; this
     * re-check means a misbehaving response can never cross tenants.
     */
    void requireTenant(String resourceType, Object resourceId, String returnedTenantId, String callerTenantId) {
        if (!callerTenantId.equals(returnedTenantId)) {
            throw new ExternalTenantMismatchException(serviceName, resourceType, resourceId);
        }
    }

    static String requireCallerTenant(String callerTenantId) {
        if (callerTenantId == null || callerTenantId.isBlank()) {
            throw new IllegalArgumentException("callerTenantId is required");
        }
        return callerTenantId;
    }

    private ExternalServiceException translateStatus(RestClientResponseException exception, String resourceType,
                                                     Object resourceId) {
        int status = exception.getStatusCode().value();
        return switch (status) {
            case 404 -> new ExternalResourceNotFoundException(serviceName, resourceType, resourceId, exception);
            case 401 -> new ExternalServiceAuthenticationException(serviceName,
                    serviceName + " rejected the caller's token for " + resourceType + " " + resourceId, exception);
            case 403 -> new ExternalServiceAccessDeniedException(serviceName,
                    serviceName + " denied the caller access to " + resourceType + " " + resourceId, exception);
            default -> new ExternalServiceUnavailableException(serviceName,
                    serviceName + " returned HTTP " + status + " for " + resourceType + " " + resourceId, exception);
        };
    }
}
