package com.handigital.talenthiring.jobservice.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Resolves the caller's identity from a validated Auth Service access token
 * (cookie or Bearer header) — never from {@code X-Tenant-Id}/{@code X-User-Id}
 * request headers. Any such legacy headers on an incoming request are simply
 * never read by this filter or by any controller in this service; they cannot
 * override or supplement the JWT-derived identity.
 *
 * {@code userId}/{@code tenantId}/{@code permissions} all come from the token's
 * claims, exactly as issued by auth-service (dot-lowercase permission strings,
 * e.g. {@code job.manage}, {@code job.approve} — no second naming scheme).
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String ACCESS_COOKIE = "auth_access";

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    /** /internal/** authenticates service tokens only (InternalSecurityConfig), never user JWTs. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path != null && path.startsWith("/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {

        String token = extractToken(request);

        if (token != null) {
            try {
                Claims claims = jwtService.validateAccessToken(token);

                Integer userId = Integer.valueOf(claims.getSubject());
                String username = claims.get("username", String.class);
                String userType = claims.get("userType", String.class);
                String tenantId = claims.get("tenantId", String.class);

                if (tenantId == null || tenantId.isBlank()) {
                    throw new IllegalArgumentException("JWT tenantId is missing");
                }

                Set<String> permissions = extractPermissions(claims);

                AuthenticatedUser principal = new AuthenticatedUser(userId, username, userType, tenantId, permissions);

                List<SimpleGrantedAuthority> authorities = permissions.stream()
                        .map(SimpleGrantedAuthority::new)
                        .toList();

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(principal, null, authorities);

                SecurityContextHolder.getContext().setAuthentication(authentication);
                org.slf4j.MDC.put("tenantId", tenantId);
                org.slf4j.MDC.put("userId", String.valueOf(userId));
                org.slf4j.MDC.put("userRole", userType != null ? userType : "UNKNOWN");
            } catch (Exception exception) {
                // Invalid/expired/forged tokens never create an authenticated
                // SecurityContext; SecurityConfig's entry point returns 401 for
                // any protected endpoint reached without one.
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }

    /**
     * Reads the {@code permissions} claim exactly as issued by auth-service
     * (dot-lowercase strings, e.g. {@code job.manage}). Missing/null is an
     * empty set, never a default/broad grant.
     */
    private Set<String> extractPermissions(Claims claims) {
        Object permissionsClaim = claims.get("permissions");

        if (!(permissionsClaim instanceof Collection<?> collection)) {
            return Set.of();
        }

        Set<String> permissions = new LinkedHashSet<>();
        for (Object permission : collection) {
            if (permission == null) {
                continue;
            }
            String value = permission.toString().trim();
            if (!value.isBlank()) {
                permissions.add(value);
            }
        }
        return Set.copyOf(permissions);
    }

    private String extractToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (ACCESS_COOKIE.equals(cookie.getName())) {
                    String value = cookie.getValue();
                    if (value != null && !value.isBlank()) {
                        return value;
                    }
                }
            }
        }

        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            String token = authorization.substring("Bearer ".length()).trim();
            if (!token.isBlank()) {
                return token;
            }
        }

        return null;
    }
}
