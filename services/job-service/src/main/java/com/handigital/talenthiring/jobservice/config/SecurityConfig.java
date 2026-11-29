package com.handigital.talenthiring.jobservice.config;

import com.handigital.talenthiring.jobservice.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Every job-service endpoint (other than the health probe) requires a valid
 * Auth Service access token. This is the fix for the previously-unauthenticated
 * service: no controller here trusts a raw request header for identity any
 * more — {@link JwtAuthenticationFilter} is the only source of the
 * authenticated principal, and {@code @PreAuthorize} on individual endpoints
 * enforces the canonical {@code job.manage}/{@code job.approve} permissions.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {

        http
                .csrf(csrf -> csrf.disable())

                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health").permitAll()
                        // V20: read-only workflow reference data (labels of code-defined enums).
                        .requestMatchers(org.springframework.http.HttpMethod.GET,
                                com.handigital.talenthiring.jobservice.controller.JobReferenceController.REFERENCE_PATH)
                        .permitAll()
                        .anyRequest().authenticated()
                )

                .exceptionHandling(exceptionHandling ->
                        exceptionHandling.authenticationEntryPoint(
                                (request, response, exception) -> {
                                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                                    response.setContentType("application/json");
                                    response.getWriter().write(
                                            "{\"status\":401,\"error\":\"AUTH_ERROR\","
                                                    + "\"message\":\"Not authenticated.\","
                                                    + "\"path\":\"" + request.getRequestURI()
                                                    + "\",\"details\":[]}");
                                })
                )

                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
