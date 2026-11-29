package com.handigital.talenthiring.notificationservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authenticates service tokens on the /internal/** filter chain only.
 *
 * Not a @Component on purpose: Spring Boot would otherwise also register it
 * as a servlet filter for every URL. It is constructed and placed solely in
 * SecurityConfig's internal chain.
 *
 * Reads only the Authorization: Bearer header — never a cookie, never a query
 * parameter — and starts every request from an empty security context, so
 * nothing but a verified service token can authenticate here. A missing or
 * invalid token simply leaves the request unauthenticated; the chain's entry
 * point answers 401.
 */
public class ServiceTokenAuthenticationFilter extends OncePerRequestFilter {

    public static final String SCOPE_AUTHORITY_PREFIX = "SCOPE_";

    private final ServiceTokenVerifier verifier;

    public ServiceTokenAuthenticationFilter(ServiceTokenVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContextHolder.clearContext();

        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            verifier.verify(authorization.substring(7).trim()).ifPresent(principal -> {
                List<SimpleGrantedAuthority> authorities = principal.scopes().stream()
                        .map(scope -> new SimpleGrantedAuthority(SCOPE_AUTHORITY_PREFIX + scope))
                        .toList();
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(principal, null, authorities));
                org.slf4j.MDC.put("tenantId", principal.tenantId());
                org.slf4j.MDC.put("userId", principal.serviceName());
                org.slf4j.MDC.put("userRole", "INTERNAL_SERVICE");
            });
        }

        chain.doFilter(request, response);
    }
}
