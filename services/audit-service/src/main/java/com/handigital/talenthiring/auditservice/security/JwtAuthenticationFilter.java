package com.handigital.talenthiring.auditservice.security;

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
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    public static final String ACCESS_COOKIE = "auth_access";

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        // If an authentication is already set (e.g., service authentication), don't overwrite it
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = extractToken(request);

            if (token != null) {
                try {
                    Claims claims = jwtService.validateAccessToken(token);

                    Integer userId = null;
                    if (claims.getSubject() != null) {
                        try {
                            userId = Integer.valueOf(claims.getSubject());
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    String username = claims.get("username", String.class);
                    String userType = claims.get("userType", String.class);
                    String tenantId = claims.get("tenantId", String.class);

                    Set<String> permissions = extractPermissions(claims);

                    AuthenticatedUser principal = new AuthenticatedUser(userId, username, userType, tenantId, permissions);

                    List<SimpleGrantedAuthority> authorities = permissions.stream()
                            .map(SimpleGrantedAuthority::new)
                            .toList();

                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(principal, null, authorities);

                    SecurityContextHolder.getContext().setAuthentication(authentication);
                    org.slf4j.MDC.put("tenantId", tenantId);
                    if (userId != null) {
                        org.slf4j.MDC.put("userId", String.valueOf(userId));
                    }
                    org.slf4j.MDC.put("userRole", userType != null ? userType : "UNKNOWN");
                } catch (Exception exception) {
                    // Authentication failures handled silently / by entry point per security logging policy
                    SecurityContextHolder.clearContext();
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private String extractToken(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = authHeader.substring(7).trim();
            if (!token.isEmpty()) {
                return token;
            }
        }

        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (ACCESS_COOKIE.equals(cookie.getName())) {
                    String value = cookie.getValue();
                    if (value != null && !value.isBlank()) {
                        return value.trim();
                    }
                }
            }
        }

        return null;
    }

    private Set<String> extractPermissions(Claims claims) {
        Object permissionsClaim = claims.get("permissions");

        if (!(permissionsClaim instanceof Collection<?> collection)) {
            return Collections.emptySet();
        }

        Set<String> result = new LinkedHashSet<>();
        for (Object item : collection) {
            if (item instanceof String s && !s.isBlank()) {
                result.add(s);
            }
        }
        return result;
    }
}
