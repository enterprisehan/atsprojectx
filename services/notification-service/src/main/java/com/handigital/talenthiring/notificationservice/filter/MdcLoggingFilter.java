package com.handigital.talenthiring.notificationservice.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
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
 * Extracts incoming X-Correlation-Id (or assigns a new UUID), sets HTTP request
 * metadata into MDC, sets response header, and clears MDC after completion.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcLoggingFilter extends OncePerRequestFilter {

    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    public static final String MDC_CORRELATION_ID = "correlationId";
    public static final String MDC_HTTP_METHOD = "httpMethod";
    public static final String MDC_API_ENDPOINT = "apiEndpoint";
    public static final String MDC_HTTP_STATUS = "httpStatus";
    public static final String MDC_DURATION_MS = "executionDurationMs";

    private static final Pattern VALID_CORRELATION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        long startTime = System.currentTimeMillis();
        String correlationId = resolveCorrelationId(request.getHeader(CORRELATION_HEADER));

        MDC.put(MDC_CORRELATION_ID, correlationId);
        MDC.put(MDC_HTTP_METHOD, request.getMethod());
        MDC.put(MDC_API_ENDPOINT, request.getRequestURI());
        response.setHeader(CORRELATION_HEADER, correlationId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            long duration = System.currentTimeMillis() - startTime;
            MDC.put(MDC_HTTP_STATUS, String.valueOf(response.getStatus()));
            MDC.put(MDC_DURATION_MS, String.valueOf(duration));
            MDC.clear();
        }
    }

    public static String resolveCorrelationId(String incoming) {
        if (incoming != null && !incoming.isBlank()) {
            String trimmed = incoming.trim();
            if (VALID_CORRELATION.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString();
    }
}
