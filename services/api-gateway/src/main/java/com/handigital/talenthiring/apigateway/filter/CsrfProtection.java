package com.handigital.talenthiring.apigateway.filter;

import com.handigital.talenthiring.apigateway.error.GatewayErrorResponse;
import jakarta.servlet.http.Cookie;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;

/**
 * Double-submit CSRF check for the business services (job, candidate,
 * application, document, interview, offer), which authenticate the
 * {@code auth_access} cookie but have no CSRF check of their own. Same rule as
 * Auth Service's {@code CsrfFilter}, which keeps protecting the auth routes:
 *
 * <ul>
 *   <li>only unsafe methods (not GET, HEAD, OPTIONS, TRACE), so CORS preflights pass;</li>
 *   <li>only requests that carry the {@code auth_access} cookie: a Bearer-only or
 *       anonymous call has no ambient credential, so no CSRF exposure (public token
 *       links, API clients);</li>
 *   <li>{@code X-CSRF-Token} must equal the readable {@code auth_csrf} cookie,
 *       compared in constant time; only same-origin script can read it.</li>
 * </ul>
 *
 * No path is exempt: a prefix exemption could be reached through path
 * normalisation tricks, and the SPA always sends the header. Service-to-service
 * calls never pass through the gateway.
 */
public final class CsrfProtection {

    static final String ACCESS_COOKIE = "auth_access";
    static final String CSRF_COOKIE = "auth_csrf";
    static final String CSRF_HEADER = "X-CSRF-Token";
    static final String CSRF_TOKEN_INVALID = "CSRF_TOKEN_INVALID";

    private static final Set<HttpMethod> SAFE_METHODS =
            Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS, HttpMethod.TRACE);

    private static final Logger log = LoggerFactory.getLogger(CsrfProtection.class);

    private CsrfProtection() {
    }

    public static HandlerFilterFunction<ServerResponse, ServerResponse> doubleSubmit(String routeId) {
        return (request, next) -> {
            if (needsCheck(request) && !tokenMatches(request)) {
                log.info("Rejected request without a valid CSRF token: route={} method={} path={}",
                        routeId, request.method(), request.path());
                return ServerResponse.status(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(GatewayErrorResponse.of(HttpStatus.FORBIDDEN.value(), CSRF_TOKEN_INVALID,
                                "CSRF token missing or invalid.", request.path()));
            }
            return next.handle(request);
        };
    }

    private static boolean needsCheck(ServerRequest request) {
        return !SAFE_METHODS.contains(request.method()) && cookie(request, ACCESS_COOKIE) != null;
    }

    private static boolean tokenMatches(ServerRequest request) {
        String sent = request.headers().firstHeader(CSRF_HEADER);
        String expected = cookie(request, CSRF_COOKIE);
        if (sent == null || sent.isEmpty() || expected == null || expected.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(sent.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8));
    }

    private static String cookie(ServerRequest request, String name) {
        List<Cookie> cookies = request.cookies().get(name);
        if (cookies == null || cookies.isEmpty()) {
            return null;
        }
        String value = cookies.getFirst().getValue();
        return value == null || value.isEmpty() ? null : value;
    }
}
