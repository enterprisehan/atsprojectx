package com.handigital.talenthiring.apigateway.filter;

import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * Tells the services who the client is. The gateway is the edge: its direct
 * TCP peer is the client, so {@code X-Forwarded-For} is set to that address and
 * nothing else.
 *
 * <p>Any {@code X-Forwarded-For} the client sent is discarded, never appended
 * to, so a caller cannot choose the address a service's rate limiter or audit
 * log records. Auth Service and the legacy backend honour the header only from
 * their configured trusted proxies, which must therefore include the gateway.
 * A client-sent {@code X-Real-IP} is dropped as well: Auth Service falls back to
 * it whenever {@code X-Forwarded-For} is absent, so it must never reach a service
 * from the client.
 *
 * <p>Also sets {@code X-Correlation-Id} to the ID {@link CorrelationIdFilter}
 * chose for the request.
 *
 * <p>Runs after the built-in {@code RemoveXForwardedRequestHeadersFilter}
 * (order 0), which strips every client-supplied {@code X-Forwarded-*} header.
 */
@Component
public class ClientAddressForwardingFilter implements HttpHeadersFilter.RequestHttpHeadersFilter, Ordered {

    static final String X_FORWARDED_FOR = "X-Forwarded-For";
    static final String X_REAL_IP = "X-Real-IP";
    static final String X_CORRELATION_ID = CorrelationIdFilter.HEADER;
    static final String X_INTERNAL_SERVICE_KEY = "X-Internal-Service-Key";
    static final String X_SOURCE_SERVICE = "X-Source-Service";

    @Override
    public HttpHeaders apply(HttpHeaders input, ServerRequest request) {
        HttpHeaders updated = new HttpHeaders();
        updated.putAll(input);
        updated.remove(X_FORWARDED_FOR);
        updated.remove(X_REAL_IP);
        updated.remove(X_INTERNAL_SERVICE_KEY);
        updated.remove(X_SOURCE_SERVICE);
        String clientAddress = request.servletRequest().getRemoteAddr();
        if (clientAddress != null && !clientAddress.isBlank()) {
            updated.set(X_FORWARDED_FOR, clientAddress);
        }
        // The ID the edge accepted or generated (CorrelationIdFilter), never the raw client value.
        updated.set(X_CORRELATION_ID, CorrelationIdFilter.of(request.servletRequest()));
        return updated;
    }

    @Override
    public int getOrder() {
        return 100;
    }
}
