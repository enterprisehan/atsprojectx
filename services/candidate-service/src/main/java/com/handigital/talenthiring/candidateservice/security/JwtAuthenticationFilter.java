package com.handigital.talenthiring.candidateservice.security;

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
import java.util.List;

@Component
public class JwtAuthenticationFilter
        extends OncePerRequestFilter {

    private final JwtService jwtService;

    public JwtAuthenticationFilter(
            JwtService jwtService
    ) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String token = extractToken(request);

        if (token != null
                && SecurityContextHolder
                .getContext()
                .getAuthentication() == null) {

            try {
                AuthenticatedUser user =
                        jwtService.validateAndExtractUser(token);

                /*
                 * Authorities come directly from the JWT's `permissions`
                 * claim — the same source-of-truth job-service and
                 * application-service already read. Auth Service alone
                 * decides what permissions a user/role has (including
                 * tenant-customized roles); Candidate Service only
                 * consumes that decision. `userType` is carried on the
                 * principal for non-authorization use, but grants nothing
                 * by itself.
                 */
                List<SimpleGrantedAuthority> authorities =
                        user.permissions().stream()
                                .map(SimpleGrantedAuthority::new)
                                .toList();

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                user,
                                null,
                                authorities
                        );

                SecurityContextHolder
                        .getContext()
                        .setAuthentication(authentication);
                org.slf4j.MDC.put("tenantId", user.tenantId());
                org.slf4j.MDC.put("userId", String.valueOf(user.userId()));
                org.slf4j.MDC.put("userRole", user.userType() != null ? user.userType() : "UNKNOWN");

            } catch (Exception ex) {
                SecurityContextHolder.clearContext();

                response.setStatus(
                        HttpServletResponse.SC_UNAUTHORIZED
                );

                response.setContentType(
                        "application/json"
                );

                response.getWriter().write(
                        "{\"message\":\"Invalid or expired authentication token\"}"
                );

                return;
            }
        }

        filterChain.doFilter(
                request,
                response
        );
    }

    private String extractToken(
            HttpServletRequest request
    ) {

        /*
         * Auth Service first uses auth_access cookie.
         */
        Cookie[] cookies = request.getCookies();

        if (cookies != null) {
            for (Cookie cookie : cookies) {

                if ("auth_access".equals(
                        cookie.getName()
                )) {
                    String value = cookie.getValue();

                    if (value != null
                            && !value.isBlank()) {
                        return value;
                    }
                }
            }
        }

        /*
         * Bearer token fallback.
         */
        String authorization =
                request.getHeader("Authorization");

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