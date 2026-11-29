package com.handigital.talenthiring.discoveryserver.config;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;

import static org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern;

/**
 * Two boundaries, three accounts (see {@link DiscoverySecurityProperties}):
 *
 * <ul>
 *   <li>Registry API (/eureka/** minus the dashboard's static files): Eureka
 *       clients only, stateless HTTP Basic, CSRF off. The client account may
 *       register and read; the optional registry-reader account (the API
 *       Gateway) may only read {@code GET /eureka/apps/**}.</li>
 *   <li>Everything else (dashboard, login, actuator): people only, form login
 *       with a session, CSRF on. Health alone is public.</li>
 * </ul>
 *
 * No account works on the other boundary.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(DiscoverySecurityProperties.class)
public class SecurityConfig {

    public static final String CLIENT_ROLE = "EUREKA_CLIENT";
    public static final String DASHBOARD_ROLE = "EUREKA_DASHBOARD";
    /** Read-only: the registry listing and its delta, one application, one instance. Nothing else. */
    public static final String READER_ROLE = "EUREKA_REGISTRY_READER";

    /**
     * Served by Eureka's Jersey filter. The dashboard's CSS, JS, fonts and
     * images are also under /eureka/ and belong to the dashboard boundary.
     */
    static final RequestMatcher REGISTRY_API = new AndRequestMatcher(
            pathPattern("/eureka/**"),
            new NegatedRequestMatcher(new OrRequestMatcher(
                    pathPattern("/eureka/css/**"),
                    pathPattern("/eureka/js/**"),
                    pathPattern("/eureka/fonts/**"),
                    pathPattern("/eureka/images/**"))));

    /**
     * Eureka clients send preemptive HTTP Basic (from the user info in their
     * defaultZone URL) on every call: register (POST /eureka/apps/{app}),
     * heartbeat and status changes (PUT), cancel and override removal (DELETE),
     * registry fetches (GET). They hold no session and no CSRF token, so CSRF is
     * off on this chain only. That is safe because nothing ambient
     * authenticates here: the chain is stateless (a dashboard session cookie is
     * ignored), and 401s carry no WWW-Authenticate challenge, so browsers never
     * prompt for, or cache, Basic credentials for this server.
     *
     * <p>Only the client operations are allowed. Peer replication, ASG and
     * server-info endpoints are denied: this server is standalone. The reader
     * gets GET on /eureka/apps/** and nothing else: no register, heartbeat,
     * status change, override removal or cancel, and no vips/svips/instances.
     * The GET rule comes first, so the client account keeps every method there.
     */
    @Bean
    @Order(1)
    public SecurityFilterChain registryApiFilterChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher(REGISTRY_API)
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(pathPattern(HttpMethod.GET, "/eureka/apps/**"))
                                .hasAnyRole(CLIENT_ROLE, READER_ROLE)
                        .requestMatchers(pathPattern("/eureka/apps/**")).hasRole(CLIENT_ROLE)
                        .requestMatchers(pathPattern(HttpMethod.GET, "/eureka/vips/**")).hasRole(CLIENT_ROLE)
                        .requestMatchers(pathPattern(HttpMethod.GET, "/eureka/svips/**")).hasRole(CLIENT_ROLE)
                        .requestMatchers(pathPattern(HttpMethod.GET, "/eureka/instances/**")).hasRole(CLIENT_ROLE)
                        .anyRequest().denyAll()
                )
                .httpBasic(basic -> basic.authenticationEntryPoint(notAuthenticated()))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(notAuthenticated())
                        .accessDeniedHandler(accessDenied())
                );
        return http.build();
    }

    /** Dashboard and actuator: a browser UI, so session login and CSRF protection stay on. */
    @Bean
    @Order(2)
    public SecurityFilterChain dashboardFilterChain(HttpSecurity http) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        // Lets a rejection (e.g. 403 for a missing CSRF token) render as itself instead
                        // of a login redirect. Only error dispatches: a direct request to /error is not.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(pathPattern(HttpMethod.GET, "/actuator/health")).permitAll()
                        .requestMatchers(pathPattern(HttpMethod.GET, "/actuator/health/**")).permitAll()
                        .anyRequest().hasRole(DASHBOARD_ROLE)
                )
                .formLogin(form -> form.permitAll())
                .logout(logout -> logout.permitAll());
        return http.build();
    }

    @Bean
    public UserDetailsService registryAccounts(DiscoverySecurityProperties properties, PasswordEncoder passwordEncoder) {
        properties.validate();
        InMemoryUserDetailsManager accounts = new InMemoryUserDetailsManager(
                User.withUsername(properties.client().username())
                        .password(passwordEncoder.encode(properties.client().password()))
                        .roles(CLIENT_ROLE)
                        .build(),
                User.withUsername(properties.dashboard().username())
                        .password(passwordEncoder.encode(properties.dashboard().password()))
                        .roles(DASHBOARD_ROLE)
                        .build());
        // Unset, the reader account does not exist: nothing can authenticate as it.
        if (properties.registryReaderConfigured()) {
            accounts.createUser(User.withUsername(properties.registryReader().username())
                    .password(passwordEncoder.encode(properties.registryReader().password()))
                    .roles(READER_ROLE)
                    .build());
        }
        return accounts;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    private static AuthenticationEntryPoint notAuthenticated() {
        return (request, response, exception) -> write(response, HttpServletResponse.SC_UNAUTHORIZED, "AUTH_ERROR");
    }

    private static AccessDeniedHandler accessDenied() {
        return (request, response, exception) -> write(response, HttpServletResponse.SC_FORBIDDEN, "PERMISSION_DENIED");
    }

    private static void write(HttpServletResponse response, int status, String error) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":" + status + ",\"error\":\"" + error + "\"}");
    }
}
