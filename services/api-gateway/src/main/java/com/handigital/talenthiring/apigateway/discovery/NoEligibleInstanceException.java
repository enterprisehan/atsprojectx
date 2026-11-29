package com.handigital.talenthiring.apigateway.discovery;

import org.springframework.web.client.ResourceAccessException;

/**
 * No admitted instance of a route's service is registered (none at all, none
 * UP, or only ones the allowlist rejects). Passed to UpstreamFailureResponses,
 * which answers it as it answers a service that refuses connections (a
 * {@link ResourceAccessException}): the gateway's fixed JSON
 * {@code 502 UPSTREAM_UNAVAILABLE}. The message is fixed text: no host, port or
 * registry data.
 */
public class NoEligibleInstanceException extends ResourceAccessException {

    public NoEligibleInstanceException() {
        super("No eligible instance is registered for this route.");
    }
}
