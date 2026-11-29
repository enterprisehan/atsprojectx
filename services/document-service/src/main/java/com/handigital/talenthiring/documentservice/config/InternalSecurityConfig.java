package com.handigital.talenthiring.documentservice.config;

import com.handigital.talenthiring.documentservice.controller.InternalApplicationResumeController;
import com.handigital.talenthiring.documentservice.security.ApplicationServiceTokenVerifier;
import com.handigital.talenthiring.documentservice.security.ServiceTokenAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Service-to-service boundary. Only an Application Service token
 * authenticates on /internal/**; staff JWTs, candidate JWTs and the
 * auth_access cookie never do. The only reachable action is storing the
 * resume of the one application the token is bound to; everything else —
 * including any read, download or delete — is denied. Separate from
 * SecurityConfig, whose /api chain is unchanged. The API gateway reserves
 * /internal and never routes it, so it is reachable only inside the backend
 * network.
 */
@Configuration
public class InternalSecurityConfig {

    /**
     * With document.internal-resume-upload.enabled=false (the default) every
     * /internal/** request is denied — a valid, correctly scoped token gets
     * 403 — and nothing reaches a controller.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain internalServiceFilterChain(
            HttpSecurity http,
            ApplicationServiceTokenVerifier verifier,
            @Value("${" + ApplicationServiceTokenVerifier.ENABLED_PROPERTY + ":false}") boolean resumeUploadEnabled)
            throws Exception {
        http
                .securityMatcher("/internal/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    if (resumeUploadEnabled) {
                        auth.requestMatchers(HttpMethod.POST, InternalApplicationResumeController.APPLICATION_RESUME_PATH)
                                .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                        + ApplicationServiceTokenVerifier.APPLICATION_RESUME_SCOPE);
                    }
                    auth.anyRequest().denyAll();
                })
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
