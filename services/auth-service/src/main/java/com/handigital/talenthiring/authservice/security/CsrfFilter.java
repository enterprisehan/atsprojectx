package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.core.CookieService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Double-submit CSRF protection for cookie-authenticated requests — direct port
 * of Python's {@code app/core/csrf.py}.
 *
 * Bearer-token calls are inherently CSRF-safe (a cross-site page cannot add an
 * Authorization header), so this only applies to requests that carry the
 * HttpOnly access cookie. An unsafe request that IS cookie-authenticated must
 * also echo the readable CSRF cookie back in {@code X-CSRF-Token}; only
 * same-origin JavaScript can read that cookie.
 */
@Component
public class CsrfFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    // Credential endpoints run before a session exists (or deliberately replace
    // it), so they are exempt even when a stale cookie is still attached.
    private static final Set<String> EXEMPT_SUFFIXES = Set.of(
            "/auth/login", "/auth/login/recruiter", "/auth/login/management",
            "/auth/refresh", "/auth/logout", "/auth/signup", "/auth/signup-onetime",
            "/auth/generate_otp", "/auth/reset_password", "/auth/candidate/activate");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {

        if (!needsCheck(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String sent = request.getHeader("X-CSRF-Token");
        String expected = cookieValue(request, CookieService.CSRF_COOKIE);

        if (sent == null || expected == null || !constantTimeEquals(sent, expected)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(
                    "{\"status\":403,\"error\":\"CSRF_TOKEN_INVALID\","
                            + "\"message\":\"CSRF token missing or invalid.\","
                            + "\"path\":\"" + request.getRequestURI() + "\",\"details\":[]}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean needsCheck(HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return false;
        }
        // Not cookie-authenticated -> no ambient credential -> no CSRF exposure.
        if (cookieValue(request, CookieService.ACCESS_COOKIE) == null) {
            return false;
        }
        String path = request.getRequestURI();
        return EXEMPT_SUFFIXES.stream().noneMatch(path::endsWith);
    }

    private String cookieValue(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
