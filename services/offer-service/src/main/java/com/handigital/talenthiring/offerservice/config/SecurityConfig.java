package com.handigital.talenthiring.offerservice.config;

import com.handigital.talenthiring.offerservice.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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

    /*
     * Candidate-facing offer links. The candidate has no staff account, so
     * these are authorised by a signed public offer token (later phase), not
     * by the auth_access JWT.
     */
    public static final String PUBLIC_OFFER_REVIEW_PATH = "/api/v1/offers/public/review";
    public static final String PUBLIC_OFFER_RESPOND_PATH = "/api/v1/offers/public/respond";
    public static final String PUBLIC_RATE_CARD_REVIEW_PATH = "/api/v1/rate-cards/public/review";
    public static final String PUBLIC_RATE_CARD_RESPOND_PATH = "/api/v1/rate-cards/public/respond";

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    @Bean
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
                                HttpMethod.GET,
                                "/actuator/health"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.GET,
                                PUBLIC_OFFER_REVIEW_PATH,
                                PUBLIC_RATE_CARD_REVIEW_PATH
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.POST,
                                PUBLIC_OFFER_RESPOND_PATH,
                                PUBLIC_RATE_CARD_RESPOND_PATH
                        ).permitAll()

                        .anyRequest().authenticated()
                )

                .exceptionHandling(exceptionHandling -> exceptionHandling
                        .authenticationEntryPoint(
                                (request, response, exception) ->
                                        writeError(
                                                request,
                                                response,
                                                HttpServletResponse.SC_UNAUTHORIZED,
                                                "AUTH_ERROR",
                                                "Not authenticated."
                                        )
                        )
                        .accessDeniedHandler(
                                (request, response, exception) ->
                                        writeError(
                                                request,
                                                response,
                                                HttpServletResponse.SC_FORBIDDEN,
                                                "PERMISSION_DENIED",
                                                "You do not have permission to perform this action."
                                        )
                        )
                )

                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    /** Same envelope as ApiErrorResponse / GlobalExceptionHandler. */
    private static void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            int status,
            String error,
            String message
    ) throws IOException {

        response.setStatus(status);

        response.setContentType(
                "application/json"
        );

        response.getWriter().write(
                "{\"status\":" + status + ","
                        + "\"error\":\"" + error + "\","
                        + "\"message\":\"" + message + "\","
                        + "\"path\":\""
                        + request.getRequestURI()
                        + "\","
                        + "\"details\":[]}"
        );
    }
}
