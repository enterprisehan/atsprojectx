package com.handigital.talenthiring.jobservice.client;

import java.util.Collection;
import java.util.Map;

/**
 * Job-service's HTTP client to auth-service's {@code GET /api/v1/users/names},
 * forwarding the caller's own {@code Authorization} value so the lookup is
 * scoped to the caller's tenant by auth-service itself.
 */
public interface AuthUserLookupClient {

    /**
     * Display names keyed by user id. Ids auth-service does not return (unknown
     * or another tenant's) are simply absent. Throws
     * {@link com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException}
     * when auth-service cannot answer.
     */
    Map<Integer, String> findNames(Collection<Integer> userIds, String authorization);
}
