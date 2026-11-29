package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.service.PermissionService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Set;

/**
 * Resolves the caller from the {@code auth_access} HttpOnly cookie (falling back
 * to a Bearer header for Swagger / service-to-service calls, matching Python's
 * {@code get_current_user} dual lookup), re-derives their role/permissions from
 * the *current* DB row (never trusts stale JWT claims for authorization), and
 * populates them as Spring Security {@link GrantedAuthority}s (ticket §12).
 *
 * Also enforces the multi-tenancy trust boundary (ticket §14): if the caller
 * sends {@code X-Tenant-Id}, it must match the tenant on their own account or
 * the request is rejected — it is never used to select someone else's tenant.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String TENANT_HEADER = "X-Tenant-Id";

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final PermissionService permissionService;

    public JwtAuthenticationFilter(JwtService jwtService, UserRepository userRepository,
                                    PermissionService permissionService) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.permissionService = permissionService;
    }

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
                Claims claims = jwtService.validateToken(token, "access");
                Integer userId = Integer.valueOf(claims.getSubject());

                User user = userRepository.findById(userId).orElse(null);
                if (user != null && Boolean.TRUE.equals(user.getActive())) {

                    String headerTenant = request.getHeader(TENANT_HEADER);
                    if (headerTenant != null && !headerTenant.isBlank()
                            && !headerTenant.equals(user.getTenantId())) {
                        writeForbidden(response, request.getRequestURI());
                        return;
                    }

                    Set<String> permissions = permissionService.permissionsFor(user.getTenantId(), user.getUserType());
                    List<GrantedAuthority> authorities = permissions.stream()
                            .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                            .toList();

                    AuthenticatedUser principal = new AuthenticatedUser(
                            user.getId(), user.getUsername(), user.getUserType(), user.getTenantId());

                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(principal, null, authorities);
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                    org.slf4j.MDC.put("tenantId", user.getTenantId());
                    org.slf4j.MDC.put("userId", String.valueOf(user.getId()));
                    org.slf4j.MDC.put("userRole", user.getUserType() != null ? user.getUserType() : "UNKNOWN");
                }
            } catch (Exception exception) {
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }

    private String extractToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (CookieService.ACCESS_COOKIE.equals(cookie.getName())) {
                    return cookie.getValue();
                }
            }
        }
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            return authHeader.substring("Bearer ".length());
        }
        return null;
    }

    private void writeForbidden(HttpServletResponse response, String path) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(
                "{\"status\":403,\"error\":\"TENANT_MISMATCH\","
                        + "\"message\":\"The X-Tenant-Id header does not match the authenticated tenant.\","
                        + "\"path\":\"" + path + "\",\"details\":[]}");
    }
}
