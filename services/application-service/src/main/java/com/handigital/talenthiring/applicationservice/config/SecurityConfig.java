package com.handigital.talenthiring.applicationservice.config;

import com.handigital.talenthiring.applicationservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.applicationservice.security.ServiceTokenAuthenticationFilter;
import com.handigital.talenthiring.applicationservice.security.ServiceTokenVerifier;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.io.IOException;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    public static final String INTERNAL_PATHS = "/internal/**";
    public static final String OFFER_OUTCOME_PATH = "/internal/v1/applications/*/offer-outcome";
    public static final String HIRING_OUTCOME_PATH = "/internal/v1/applications/*/hiring-outcome";
    public static final String INTERVIEW_PANEL_OUTCOME_PATH = "/internal/v1/applications/*/interview-panel-outcome";

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ServiceTokenVerifier serviceTokenVerifier;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            ServiceTokenVerifier serviceTokenVerifier
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.serviceTokenVerifier = serviceTokenVerifier;
    }

    /**
     * Service-to-service boundary. Only service tokens (each calling service's
     * own RS256 key) authenticate here; staff JWTs, the auth_access cookie and the
     * candidate's public offer token never do. Not proxied by Vite or nginx,
     * which only forward /api/**.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain internalServiceFilterChain(
            HttpSecurity http
    ) throws Exception {

        http
                .securityMatcher(INTERNAL_PATHS)
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, OFFER_OUTCOME_PATH)
                        .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                + ServiceTokenVerifier.OFFER_OUTCOME_SCOPE)
                        .requestMatchers(HttpMethod.POST, HIRING_OUTCOME_PATH)
                        .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                + ServiceTokenVerifier.HIRING_OUTCOME_SCOPE)
                        .requestMatchers(HttpMethod.POST, INTERVIEW_PANEL_OUTCOME_PATH)
                        .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                + ServiceTokenVerifier.INTERVIEW_PANEL_OUTCOME_SCOPE)
                        .anyRequest().denyAll()
                )
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint((request, response, exception) ->
                                writeError(request, response, HttpServletResponse.SC_UNAUTHORIZED,
                                        "AUTH_ERROR", "Not authenticated."))
                        .accessDeniedHandler((request, response, exception) ->
                                writeError(request, response, HttpServletResponse.SC_FORBIDDEN,
                                        "PERMISSION_DENIED", "This service is not allowed to perform this action."))
                )
                .addFilterBefore(
                        new ServiceTokenAuthenticationFilter(serviceTokenVerifier),
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http
    ) throws Exception {

        http
                .csrf(csrf -> csrf.disable())

                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/actuator/health",
                                "/api/v1/application-logistics/**"
                        ).permitAll()

                        .anyRequest().authenticated()
                )

                .exceptionHandling(exceptionHandling ->
                        exceptionHandling.authenticationEntryPoint(
                                (request, response, exception) -> {

                                    response.setStatus(
                                            HttpServletResponse.SC_UNAUTHORIZED
                                    );

                                    response.setContentType(
                                            "application/json"
                                    );

                                    response.getWriter().write(
                                            "{\"status\":401,"
                                                    + "\"error\":\"AUTH_ERROR\","
                                                    + "\"message\":\"Not authenticated.\","
                                                    + "\"path\":\""
                                                    + request.getRequestURI()
                                                    + "\","
                                                    + "\"details\":[]}"
                                    );
                                }
                        )
                )

                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    private static void writeError(HttpServletRequest request, HttpServletResponse response, int status,
                                   String error, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":" + status + ","
                + "\"error\":\"" + error + "\","
                + "\"message\":\"" + message + "\","
                + "\"path\":\"" + request.getRequestURI() + "\","
                + "\"details\":[]}");
    }
}