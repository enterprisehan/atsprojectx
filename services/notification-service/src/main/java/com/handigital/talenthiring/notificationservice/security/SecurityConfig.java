package com.handigital.talenthiring.notificationservice.security;

import com.handigital.talenthiring.notificationservice.dto.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;

/**
 * Notification Service has no staff/user authentication at all in Phase 11B:
 * no auth-service key, no staff JWT filter, no auth_access cookie. Its only
 * authenticated surface is the service-token boundary on /internal/**; the
 * fallback chain exposes the health probe and denies everything else.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    public static final String INTERNAL_PATHS = "/internal/**";
    public static final String NOTIFICATIONS_PATH = "/internal/v1/notifications";
    public static final String HEALTH_PATH = "/actuator/health";

    private final ServiceTokenVerifier serviceTokenVerifier;
    private final JsonMapper jsonMapper;

    public SecurityConfig(ServiceTokenVerifier serviceTokenVerifier, JsonMapper jsonMapper) {
        this.serviceTokenVerifier = serviceTokenVerifier;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Service-to-service boundary. Only service tokens (Offer Service's own
     * RS256 key) authenticate here; staff JWTs, cookies and candidate-facing
     * tokens never do. Not proxied by Vite or nginx, which only forward /api/**.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain internalServiceFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher(INTERNAL_PATHS)
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, NOTIFICATIONS_PATH)
                        .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                + ServiceTokenVerifier.NOTIFICATION_WRITE_SCOPE)
                        .anyRequest().denyAll()
                )
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint(notAuthenticated())
                        .accessDeniedHandler(accessDenied("This service is not allowed to perform this action."))
                )
                .addFilterBefore(
                        new ServiceTokenAuthenticationFilter(serviceTokenVerifier),
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    /** Everything outside /internal/**: only the health probe is reachable. */
    @Bean
    @Order(2)
    public SecurityFilterChain fallbackFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, HEALTH_PATH).permitAll()
                        .anyRequest().denyAll()
                )
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint(notAuthenticated())
                        .accessDeniedHandler(accessDenied("You do not have permission to perform this action."))
                );

        return http.build();
    }

    private AuthenticationEntryPoint notAuthenticated() {
        return (request, response, exception) ->
                writeError(request, response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_ERROR", "Not authenticated.");
    }

    private AccessDeniedHandler accessDenied(String message) {
        return (request, response, exception) ->
                writeError(request, response, HttpServletResponse.SC_FORBIDDEN, "PERMISSION_DENIED", message);
    }

    /** Same envelope as ApiErrorResponse; never echoes token, claim or key details. */
    private void writeError(HttpServletRequest request, HttpServletResponse response, int status,
                            String error, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        jsonMapper.writeValue(response.getOutputStream(),
                new ApiErrorResponse(status, error, message, request.getRequestURI(), List.of()));
    }
}
