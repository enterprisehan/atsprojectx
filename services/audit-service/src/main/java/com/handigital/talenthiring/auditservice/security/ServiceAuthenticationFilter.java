package com.handigital.talenthiring.auditservice.security;

import com.handigital.talenthiring.auditservice.config.AuditProperties;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Set;

@Component
public class ServiceAuthenticationFilter extends OncePerRequestFilter {

    public static final String INTERNAL_KEY_HEADER = "X-Internal-Service-Key";
    public static final String SOURCE_SERVICE_HEADER = "X-Source-Service";
    public static final String TENANT_HEADER = "X-Tenant-ID";
    public static final String AUDIT_WRITE_AUTHORITY = "SCOPE_audit.events:write";

    public static final Set<String> ALLOWED_SOURCE_SERVICES = Set.of(
            "auth-service",
            "job-service",
            "candidate-service",
            "application-service",
            "interview-service",
            "offer-service",
            "document-service",
            "notification-service",
            "ai-service",
            "internal-service",
            "audit-service"
    );

    private final AuditProperties auditProperties;
    private final JwtService jwtService;

    public ServiceAuthenticationFilter(AuditProperties auditProperties, JwtService jwtService) {
        this.auditProperties = auditProperties;
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        // Check internal service secret header or Bearer secret
        String internalKey = request.getHeader(INTERNAL_KEY_HEADER);
        String configuredSecret = auditProperties.getInternalSecret();

        if (internalKey != null && configuredSecret != null && !configuredSecret.isBlank() && configuredSecret.equals(internalKey.trim())) {
            String sourceService = request.getHeader(SOURCE_SERVICE_HEADER);
            if (sourceService == null || sourceService.isBlank()) {
                sourceService = "internal-service";
            } else {
                sourceService = sourceService.trim().toLowerCase();
            }

            if (!ALLOWED_SOURCE_SERVICES.contains(sourceService)) {
                // Unknown/unauthorized source service name rejected
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }

            String tenantId = request.getHeader(TENANT_HEADER);

            ServicePrincipal principal = new ServicePrincipal(
                    sourceService,
                    tenantId != null ? tenantId.trim() : "*",
                    Set.of(ServicePrincipal.AUDIT_WRITE_SCOPE)
            );

            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    principal, null, List.of(new SimpleGrantedAuthority(AUDIT_WRITE_AUTHORITY))
            );
            SecurityContextHolder.getContext().setAuthentication(authentication);
            org.slf4j.MDC.put("tenantId", principal.tenantId());
            org.slf4j.MDC.put("userId", principal.serviceName());
            org.slf4j.MDC.put("userRole", "INTERNAL_SERVICE");
        } else {
            // Check if Bearer token matches internal secret or is a valid service token
            String authHeader = request.getHeader("Authorization");
            if (authHeader != null && authHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
                String token = authHeader.substring(7).trim();
                if (configuredSecret != null && !configuredSecret.isBlank() && configuredSecret.equals(token)) {
                    String sourceService = request.getHeader(SOURCE_SERVICE_HEADER);
                    ServicePrincipal principal = new ServicePrincipal(
                            sourceService != null ? sourceService.trim() : "internal-service",
                            "*",
                            Set.of(ServicePrincipal.AUDIT_WRITE_SCOPE)
                    );
                    UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                            principal, null, List.of(new SimpleGrantedAuthority(AUDIT_WRITE_AUTHORITY))
                    );
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                } else if (token.contains(".")) {
                    try {
                        Claims claims = jwtService.validateAccessToken(token);
                        String tokenType = claims.get("type", String.class);
                        String scope = claims.get("scope", String.class);
                        if ("service".equalsIgnoreCase(tokenType) && scope != null && scope.contains(ServicePrincipal.AUDIT_WRITE_SCOPE)) {
                            String issuer = claims.getIssuer();
                            String tenantId = claims.get("tenantId", String.class);
                            ServicePrincipal principal = new ServicePrincipal(
                                    issuer != null ? issuer : claims.getSubject(),
                                    tenantId,
                                    Set.of(ServicePrincipal.AUDIT_WRITE_SCOPE)
                            );
                            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                                    principal, null, List.of(new SimpleGrantedAuthority(AUDIT_WRITE_AUTHORITY))
                            );
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                        }
                    } catch (Exception ignored) {
                        // Not a valid service token; let JwtAuthenticationFilter try if it's a user token
                    }
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
