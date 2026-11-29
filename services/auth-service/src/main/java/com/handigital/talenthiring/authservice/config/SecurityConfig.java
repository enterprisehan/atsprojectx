package com.handigital.talenthiring.authservice.config;

import com.handigital.talenthiring.authservice.controller.InternalActivationLinkController;
import com.handigital.talenthiring.authservice.controller.InternalCandidateAccountController;
import com.handigital.talenthiring.authservice.security.ApplicationServiceTokenVerifier;
import com.handigital.talenthiring.authservice.security.CsrfFilter;
import com.handigital.talenthiring.authservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.authservice.security.NotificationServiceTokenVerifier;
import com.handigital.talenthiring.authservice.security.RateLimitFilter;
import com.handigital.talenthiring.authservice.security.ServiceTokenAuthenticationFilter;
import com.handigital.talenthiring.authservice.security.ServiceTokenVerifier;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final CsrfFilter csrfFilter;
    private final RateLimitFilter rateLimitFilter;
    private final List<ServiceTokenVerifier> serviceTokenVerifiers;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter,
                           CsrfFilter csrfFilter,
                           RateLimitFilter rateLimitFilter,
                           List<ServiceTokenVerifier> serviceTokenVerifiers) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.csrfFilter = csrfFilter;
        this.rateLimitFilter = rateLimitFilter;
        this.serviceTokenVerifiers = List.copyOf(serviceTokenVerifiers);
    }

    /**
     * Service-to-service boundary. Only service tokens authenticate here, each
     * caller with its own RS256 key and only its own scope:
     *   Notification Service → activation-link resolution (Step 3);
     *   Application Service  → candidate account provisioning (Step 4).
     * Access tokens, cookies and activation tokens never do. Everything else
     * is denied. Not proxied by Vite or nginx, which only forward /api/**.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain internalServiceFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/internal/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, InternalActivationLinkController.RESOLVE_PATH)
                        .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                + NotificationServiceTokenVerifier.RESOLVE_SCOPE)
                        .requestMatchers(HttpMethod.POST, InternalCandidateAccountController.PROVISION_PATH)
                        .hasAuthority(ServiceTokenAuthenticationFilter.SCOPE_AUTHORITY_PREFIX
                                + ApplicationServiceTokenVerifier.PROVISION_SCOPE)
                        .anyRequest().denyAll()
                )
                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint((request, response, exception) ->
                                writeError(response, request.getRequestURI(), HttpServletResponse.SC_UNAUTHORIZED,
                                        "AUTH_ERROR", "Not authenticated."))
                        .accessDeniedHandler((request, response, exception) ->
                                writeError(response, request.getRequestURI(), HttpServletResponse.SC_FORBIDDEN,
                                        "PERMISSION_DENIED", "This service is not allowed to perform this action."))
                )
                .addFilterBefore(new ServiceTokenAuthenticationFilter(serviceTokenVerifiers),
                        UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private static void writeError(HttpServletResponse response, String path, int status, String error, String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":" + status + ",\"error\":\"" + error + "\",\"message\":\""
                + message + "\",\"path\":\"" + path + "\",\"details\":[]}");
    }

    @Bean
    @Order(2)
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {

        http
                // Spring's built-in synchronizer-token CSRF is replaced by our own
                // double-submit CsrfFilter (ticket §9/§19), which pairs with the
                // HttpOnly auth cookie the way Python's app/core/csrf.py does.
                .csrf(csrf -> csrf.disable())

                .cors(cors -> {
                })

                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/api/v1/auth/login",
                                "/api/v1/auth/login/recruiter",
                                "/api/v1/auth/login/management",
                                "/api/v1/auth/refresh",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/signup-onetime",
                                "/api/v1/auth/verify/**",
                                "/api/v1/auth/generate_otp",
                                "/api/v1/auth/reset_password",
                                "/api/v1/auth/candidate/activate",
                                "/actuator/health",
                                "/actuator/health/liveness",
                                "/actuator/health/readiness"
                        ).permitAll()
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

                // Order: throttle first (even failed/unauthenticated attempts count
                // against the limit), then CSRF, then resolve identity.
                .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(csrfFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /*
     * RateLimitFilter, CsrfFilter and JwtAuthenticationFilter are @Component
     * beans so they can be injected above, and they run only where
     * securityFilterChain adds them. Without these disabled registrations Spring
     * Boot would ALSO register each as a plain servlet filter on every URL,
     * running after the security chains — so on /internal/** the JWT filter would
     * treat a verified service token as an access token, fail it and clear the
     * security context before the controller saw its ServicePrincipal.
     */

    @Bean
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilterServletRegistration(RateLimitFilter filter) {
        return disabledServletRegistration(filter);
    }

    @Bean
    public FilterRegistrationBean<CsrfFilter> csrfFilterServletRegistration(CsrfFilter filter) {
        return disabledServletRegistration(filter);
    }

    @Bean
    public FilterRegistrationBean<JwtAuthenticationFilter> jwtAuthenticationFilterServletRegistration(
            JwtAuthenticationFilter filter) {
        return disabledServletRegistration(filter);
    }

    private static <T extends jakarta.servlet.Filter> FilterRegistrationBean<T> disabledServletRegistration(T filter) {
        FilterRegistrationBean<T> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
