package com.handigital.talenthiring.authservice.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

public class ServiceTokenAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenAuthenticationFilter.class);
    public static final String SCOPE_AUTHORITY_PREFIX = "SCOPE_";

    private final List<ServiceTokenVerifier> verifiers;
    private final SecurityContextRepository securityContextRepository = new RequestAttributeSecurityContextRepository();

    public ServiceTokenAuthenticationFilter(List<ServiceTokenVerifier> verifiers) {
        this.verifiers = List.copyOf(verifiers);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContextHolder.clearContext();

        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            String token = authorization.substring(7).trim();
            for (ServiceTokenVerifier verifier : verifiers) {
                Optional<ServicePrincipal> principalOpt = verifier.verify(token);
                if (principalOpt.isPresent()) {
                    ServicePrincipal principal = principalOpt.get();
                    List<SimpleGrantedAuthority> authorities = principal.scopes().stream()
                            .map(scope -> new SimpleGrantedAuthority(SCOPE_AUTHORITY_PREFIX + scope))
                            .toList();
                    SecurityContext context = SecurityContextHolder.createEmptyContext();
                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(principal, null, authorities);
                    context.setAuthentication(authentication);
                    SecurityContextHolder.setContext(context);
                    securityContextRepository.saveContext(context, request, response);
                    org.slf4j.MDC.put("tenantId", principal.tenantId());
                    org.slf4j.MDC.put("userId", principal.serviceName());
                    org.slf4j.MDC.put("userRole", "INTERNAL_SERVICE");
                    log.info("ServiceTokenAuthenticationFilter: authenticated principal={} with authorities={}",
                            principal.serviceName(), authorities);
                    break;
                }
            }
        }

        chain.doFilter(request, response);
    }
}
