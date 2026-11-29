package com.handigital.talenthiring.apigateway.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;

/**
 * Turns a failure to get a response from a service into the gateway's own JSON
 * error. Applied only to proxied routes, and only to failures to reach the
 * service: a response the service did send, whatever its status, is never
 * passed through here.
 *
 * <ul>
 *   <li>Response not received within the read timeout → 504 {@code UPSTREAM_TIMEOUT}.</li>
 *   <li>Anything else — refused connection, connect timeout, unknown host, I/O
 *       error → 502 {@code UPSTREAM_UNAVAILABLE}.</li>
 * </ul>
 *
 * <p>The body and the log line carry fixed text only. The exception message,
 * which names the upstream URL, host and port, is never copied anywhere.
 */
public final class UpstreamFailureResponses {

    static final String UPSTREAM_UNAVAILABLE = "UPSTREAM_UNAVAILABLE";
    static final String UPSTREAM_TIMEOUT = "UPSTREAM_TIMEOUT";

    private static final Logger log = LoggerFactory.getLogger(UpstreamFailureResponses.class);

    private UpstreamFailureResponses() {
    }

    public static ServerResponse from(String routeId, Throwable failure, ServerRequest request) {
        Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
        log.warn("Upstream request failed: route={} cause={}", routeId, cause.getClass().getName());

        if (isReadTimeout(failure)) {
            return error(HttpStatus.GATEWAY_TIMEOUT, UPSTREAM_TIMEOUT,
                    "The service did not respond in time. Please try again later.", request);
        }
        return error(HttpStatus.BAD_GATEWAY, UPSTREAM_UNAVAILABLE,
                "The service is unavailable. Please try again later.", request);
    }

    /**
     * A response timeout, as opposed to a connect timeout. The JDK's
     * {@link HttpConnectTimeoutException} extends {@link HttpTimeoutException},
     * so it is checked first: failing to connect is "unavailable", not "slow".
     */
    private static boolean isReadTimeout(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof HttpConnectTimeoutException) {
                return false;
            }
            if (t instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static ServerResponse error(HttpStatus status, String error, String message, ServerRequest request) {
        return ServerResponse.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(GatewayErrorResponse.of(status.value(), error, message, request.path()));
    }
}
