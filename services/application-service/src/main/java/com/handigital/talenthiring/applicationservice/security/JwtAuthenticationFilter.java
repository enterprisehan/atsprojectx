package com.handigital.talenthiring.applicationservice.security;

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

    public JwtAuthenticationFilter(
            JwtService jwtService
    ) {
        this.jwtService = jwtService;
    }

    /**
     * Staff tokens never apply to the service-to-service boundary. Spring Boot
     * also registers this @Component as a plain servlet filter, where it would
     * otherwise run after the /internal/** chain and clear the service
     * principal when the service token fails staff-token validation.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + "/internal/");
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

                AuthenticatedUser principal =
                        new AuthenticatedUser(
                                userId,
                                username,
                                userType,
                                tenantId,
                                permissions,
                                extractCandidateId(claims, userType)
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
     * The candidateId claim of a CANDIDATE token, or null. Ignored on any
     * other userType, and anything but a positive integer is treated as
     * absent — so a malformed claim fails closed at the candidate portal
     * instead of failing the whole request's authentication.
     */
    private Integer extractCandidateId(
            Claims claims,
            String userType
    ) {
        if (!AuthenticatedUser.CANDIDATE_USER_TYPE.equals(userType)) {
            return null;
        }

        Object claim = claims.get("candidateId");

        if (claim instanceof Integer value && value > 0) {
            return value;
        }

        if (claim instanceof Long value && value > 0 && value <= Integer.MAX_VALUE) {
            return value.intValue();
        }

        return null;
    }

    /**
     * Reads the permissions claim from the JWT.
     *
     * Auth Service stores permissions as a collection claim:
     *
     * "permissions": [
     *     "CAND_SCREEN",
     *     "INTERVIEW_FEEDBACK"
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