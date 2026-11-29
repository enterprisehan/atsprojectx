package com.handigital.talenthiring.authservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Explicit CORS allow-list (ticket §19). Authentication uses cookies, so
 * {@code allowCredentials(true)} is required — which forbids a wildcard origin
 * outright (browsers reject it), mirroring the production invariant Python
 * enforces at boot in {@code config/settings.py::validate_production_invariants}.
 */
@Configuration
public class CorsConfig {

    private final List<String> allowedOrigins;

    public CorsConfig(@Value("${auth.cors.allowed-origins:http://localhost:5173}") String allowedOrigins) {
        this.allowedOrigins = List.of(allowedOrigins.split(","));
        if (this.allowedOrigins.contains("*")) {
            throw new IllegalStateException(
                    "CRITICAL: wildcard CORS origin is prohibited when credentials are allowed.");
        }
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-CSRF-Token", "X-Tenant-Id"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
