package com.handigital.talenthiring.jobservice.config;

import com.handigital.talenthiring.jobservice.controller.InternalCandidateJobViewController;
import com.handigital.talenthiring.jobservice.security.ApplicationServiceTokenVerifier;
import com.handigital.talenthiring.jobservice.security.ServiceTokenAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Service-to-service boundary. Only an Application Service token authenticates
 * on /internal/**; staff JWTs, candidate JWTs and cookies never do. The only
 * reachable action is reading the candidate-safe view of one job; everything
 * else is denied. Separate from SecurityConfig, whose /api chain is unchanged.
 * The API gateway answers /internal/** with 404, so it is not reachable from
 * outside the backend network.
 */
@Configuration
public class InternalSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain internalServiceFilterChain(HttpSecurity http,
                                                          ApplicationServiceTokenVerifier verifier) throws Exception {
        http
                .securityMatcher("/internal/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, InternalCandidateJobViewController.CANDIDATE_VIEW_PATH)
                        .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                + ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE)
                        .anyRequest().denyAll()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, exception) ->
                                write(response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_ERROR"))
                        .accessDeniedHandler((request, response, exception) ->
                                write(response, HttpServletResponse.SC_FORBIDDEN, "PERMISSION_DENIED"))
                )
                .addFilterBefore(new ServiceTokenAuthenticationFilter(verifier), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static void write(HttpServletResponse response, int status, String error) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":" + status + ",\"error\":\"" + error + "\"}");
    }
}
