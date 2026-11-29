package com.handigital.talenthiring.apigateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One correlation ID per request, chosen at the edge. A client-supplied
 * {@code X-Correlation-Id} is kept only if it is a plain token (1-64 of
 * {@code A-Z a-z 0-9 . _ : -}, starting with a letter or digit); anything else
 * is replaced by a new UUID, so a client cannot inject log lines, oversized
 * values or other headers through it.
 *
 * <p>The ID is returned on every gateway response (proxied, gateway errors,
 * frontend files), forwarded to the service by {@link ClientAddressForwardingFilter},
 * and set in the logging MDC as {@code correlationId} for the request's log lines.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    static final String MDC_KEY = "correlationId";
    static final String ATTRIBUTE = CorrelationIdFilter.class.getName();

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long startTime = System.currentTimeMillis();
        String correlationId = accepted(request.getHeader(HEADER));
        request.setAttribute(ATTRIBUTE, correlationId);
        response.setHeader(HEADER, correlationId);

        MDC.put(MDC_KEY, correlationId);
        MDC.put("httpMethod", request.getMethod());
        MDC.put("apiEndpoint", request.getRequestURI());

        try {
            chain.doFilter(request, response);
        } finally {
            long duration = System.currentTimeMillis() - startTime;
            MDC.put("httpStatus", String.valueOf(response.getStatus()));
            MDC.put("executionDurationMs", String.valueOf(duration));
            MDC.clear();
        }
    }

    /** The client's ID if it is acceptable, otherwise a new one. */
    static String accepted(String supplied) {
        return supplied != null && VALID.matcher(supplied).matches() ? supplied : UUID.randomUUID().toString();
    }

    /** The ID chosen for this request; a new one if the filter did not run (should not happen). */
    static String of(ServletRequest request) {
        Object value = request.getAttribute(ATTRIBUTE);
        return value instanceof String id ? id : UUID.randomUUID().toString();
    }
}
