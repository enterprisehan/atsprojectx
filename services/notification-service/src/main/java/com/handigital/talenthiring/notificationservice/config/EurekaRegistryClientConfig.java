package com.handigital.talenthiring.notificationservice.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.configuration.TlsProperties;
import org.springframework.cloud.netflix.eureka.config.DiscoveryClientOptionalArgsConfiguration;
import org.springframework.cloud.netflix.eureka.http.EurekaClientHttpRequestFactorySupplier;
import org.springframework.cloud.netflix.eureka.http.RestClientDiscoveryClientOptionalArgs;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.support.BasicAuthenticationInterceptor;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;

/**
 * Authenticates the Eureka client to discovery-server with its client account,
 * as an HTTP Basic header on every registry call. Active only with
 * {@code eureka.client.enabled=true}.
 *
 * <p>The credentials are deliberately not put in {@code defaultZone}
 * ({@code http://user:password@host/eureka/}): Netflix's
 * {@code RedirectingEurekaHttpClient} logs its endpoint at INFO on every failed
 * request, and the endpoint's {@code toString()} is the full service URL, user
 * info included. So the URL stays credential-free and this replaces Spring
 * Cloud's default {@link RestClientDiscoveryClientOptionalArgs} (it backs off
 * for an existing bean) with one whose builder adds the header. The builder is
 * the Eureka client's own; no other RestClient of this service gets it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(value = "eureka.client.enabled", havingValue = "true")
@EnableConfigurationProperties(EurekaRegistryClientConfig.RegistryCredentials.class)
public class EurekaRegistryClientConfig {

    @Bean
    public RestClientDiscoveryClientOptionalArgs restClientDiscoveryClientOptionalArgs(
            RegistryCredentials credentials,
            EurekaClientHttpRequestFactorySupplier requestFactorySupplier,
            TlsProperties tlsProperties) throws GeneralSecurityException, IOException {
        credentials.validate();
        BasicAuthenticationInterceptor basicAuth = new BasicAuthenticationInterceptor(
                credentials.username(), credentials.password(), StandardCharsets.UTF_8);
        RestClientDiscoveryClientOptionalArgs args = new RestClientDiscoveryClientOptionalArgs(
                requestFactorySupplier, () -> RestClient.builder().requestInterceptor(basicAuth));
        // Same TLS handling as Spring Cloud's default bean (a no-op unless eureka.client.tls.enabled).
        DiscoveryClientOptionalArgsConfiguration.setupTLS(args, tlsProperties);
        return args;
    }

    /**
     * discovery-server's client account ({@code eureka-registry.*}). Validated
     * after binding, so a failure never reports a property value; the password
     * is never part of {@code toString()}.
     */
    @ConfigurationProperties("eureka-registry")
    public record RegistryCredentials(String username, String password) {

        /** Fails with every problem found, naming what to set. Never echoes a value. */
        public void validate() {
            List<String> problems = new ArrayList<>();
            if (username == null || username.isBlank()) {
                problems.add("EUREKA_REGISTRY_USERNAME must be set");
            } else if (username.contains(":")) {
                problems.add("EUREKA_REGISTRY_USERNAME must not contain ':'");
            }
            if (password == null || password.isBlank()) {
                problems.add("EUREKA_REGISTRY_PASSWORD must be set (in Docker: the file config/eureka-registry.password)");
            }
            if (!problems.isEmpty()) {
                throw new IllegalStateException("Eureka registration is enabled (eureka.client.enabled=true) but its "
                        + "registry credentials are not configured; there are no defaults. "
                        + String.join("; ", problems) + ".");
            }
        }

        @Override
        public String toString() {
            return "RegistryCredentials[username=" + username + ", password=<redacted>]";
        }
    }
}
