package com.handigital.talenthiring.interviewservice.security;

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

@Component
public class JwtAuthenticationFilter
        extends OncePerRequestFilter {

    public static final String ACCESS_COOKIE = "auth_access";

    private final JwtService jwtService;
    private final com.handigital.talenthiring.interviewservice.client.AuthServiceClient authServiceClient;

    @org.springframework.beans.factory.annotation.Autowired
    public JwtAuthenticationFilter(
            JwtService jwtService,
            @org.springframework.beans.factory.annotation.Autowired(required = false)
            com.handigital.talenthiring.interviewservice.client.AuthServiceClient authServiceClient
    ) {
        this.jwtService = jwtService;
        this.authServiceClient = authServiceClient;
    }

    public JwtAuthenticationFilter(
            JwtService jwtService
    ) {
        this(jwtService, null);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String token = extractToken(request);

        if (token != null) {

            try {

                Claims claims =
                        jwtService.validateAccessToken(token);

                Integer userId =
                        Integer.valueOf(
                                claims.getSubject()
                        );

                String username =
                        claims.get(
                                "username",
                                String.class
                        );

                String userType =
                        claims.get(
                                "userType",
                                String.class
                        );

                String tenantId =
                        claims.get(
                                "tenantId",
                                String.class
                        );

                if (tenantId == null || tenantId.isBlank()) {

                    throw new IllegalArgumentException(
                            "JWT tenantId is missing"
                    );
                }

                Set<String> permissions =
                        extractPermissions(claims);

                Integer candidateId = null;
                Object candidateIdClaim = claims.get("candidateId");
                if (candidateIdClaim instanceof Number num) {
                    candidateId = num.intValue();
                } else if (candidateIdClaim instanceof String s && !s.isBlank()) {
                    try {
                        candidateId = Integer.valueOf(s.trim());
                    } catch (NumberFormatException ignored) {
                        candidateId = null;
                    }
                }

                String email = claims.get("email", String.class);
                if ((email == null || email.isBlank()) && authServiceClient != null) {
                    if (username != null && username.contains("@")) {
                        email = username;
                    } else {
                        email = authServiceClient.resolveEmail(userId, token);
                    }
                }
                if (email != null) {
                    email = email.trim().toLowerCase(java.util.Locale.ROOT);
                }

                AuthenticatedUser principal =
                        new AuthenticatedUser(
                                userId,
                                username,
                                userType,
                                tenantId,
                                permissions,
                                candidateId,
                                email
                        );

                List<SimpleGrantedAuthority> authorities =
                        permissions.stream()
                                .map(
                                        SimpleGrantedAuthority::new
                                )
                                .toList();

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                principal,
                                null,
                                authorities
                        );

                SecurityContextHolder
                        .getContext()
                        .setAuthentication(
                                authentication
                        );
                org.slf4j.MDC.put("tenantId", tenantId);
                org.slf4j.MDC.put("userId", String.valueOf(userId));
                org.slf4j.MDC.put("userRole", userType != null ? userType : "UNKNOWN");

            } catch (Exception exception) {

                /*
                 * Invalid/expired JWTs are deliberately not allowed
                 * to create an authenticated SecurityContext.
                 *
                 * SecurityConfig will subsequently return 401 for
                 * protected endpoints.
                 */
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(
                request,
                response
        );
    }

    /**
     * Reads the permissions claim from the JWT.
     *
     * Auth Service stores permissions as a collection claim:
     *
     * "permissions": [
     *     "interview.schedule",
     *     "interview.feedback"
     * ]
     *
     * Missing/null permissions are treated as an empty set.
     */
    private Set<String> extractPermissions(
            Claims claims
    ) {

        Object permissionsClaim =
                claims.get("permissions");

        if (!(permissionsClaim instanceof Collection<?> collection)) {
            return Set.of();
        }

        Set<String> permissions =
                new LinkedHashSet<>();

        for (Object permission : collection) {

            if (permission == null) {
                continue;
            }

            String value =
                    permission.toString().trim();

            if (!value.isBlank()) {
                permissions.add(value);
            }
        }

        return Set.copyOf(permissions);
    }

    /**
     * Extracts the access token.
     *
     * Cookie is preferred because the application uses the
     * HttpOnly auth_access cookie.
     *
     * Authorization: Bearer <token> remains supported for
     * service/API testing.
     */
    private String extractToken(
            HttpServletRequest request
    ) {

        Cookie[] cookies =
                request.getCookies();

        if (cookies != null) {

            for (Cookie cookie : cookies) {

                if (ACCESS_COOKIE.equals(
                        cookie.getName()
                )) {

                    String value =
                            cookie.getValue();

                    if (value != null
                            && !value.isBlank()) {

                        return value;
                    }
                }
            }
        }

        String authorization =
                request.getHeader(
                        "Authorization"
                );

        if (authorization != null
                && authorization.startsWith("Bearer ")) {

            String token =
                    authorization.substring(7).trim();

            if (!token.isBlank()) {
                return token;
            }
        }

        return null;
    }
}