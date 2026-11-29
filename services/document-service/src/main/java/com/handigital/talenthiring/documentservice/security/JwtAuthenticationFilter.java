package com.handigital.talenthiring.documentservice.security;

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
 * Independently resolves the caller's identity from the Auth Service access
 * token — this is application-service's own forwarded {@code Authorization}
 * header (or cookie), re-validated here from scratch. document-service never
 * trusts application-service's say-so that a request is authenticated.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String ACCESS_COOKIE = "auth_access";

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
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
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }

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
            String tok = authorization.substring("Bearer ".length()).trim();
            if (!tok.isBlank()) {
                return tok;
            }
        }

        return null;
    }
}
