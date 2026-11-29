package com.handigital.talenthiring.apigateway.support;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Test-only safety net: no gateway test may ever reach a real Eureka registry
 * (e.g. a discovery-server on localhost:8761) or a real service (the
 * application.yaml defaults are the developer's running services on
 * localhost:8081-8087 and :8000).
 *
 * <p>Registered through {@code src/test/resources/META-INF/spring.factories}, so
 * it applies to every Spring context a test starts and is never on the
 * production classpath. Its property source is added FIRST, so it outranks
 * application.yaml, environment variables such as {@code AUTH_SERVICE_URL} or
 * {@code EUREKA_CLIENT_ENABLED}, and {@code @TestPropertySource}. Values added
 * later ({@code @DynamicPropertySource}) are re-checked by {@link TestIsolationGuard}.
 */
public class TestIsolation implements EnvironmentPostProcessor, Ordered {

    /** Port 9 (discard) refuses connections, so an unstubbed upstream fails fast. */
    static final String UNREACHABLE_SERVICE_URL = "http://127.0.0.1:9";

    /** The discard-port registry URL Eureka is pointed at without the Eureka stub opt-in. */
    static final String UNREACHABLE_EUREKA_URL = UNREACHABLE_SERVICE_URL + "/eureka/";

    /**
     * Set by a test that runs its own 127.0.0.1 registry stub. Without it, Eureka
     * is off and points nowhere, whatever the environment says.
     */
    public static final String EUREKA_STUB_PROPERTY = "test-support.eureka-stub";

    /**
     * Set by a test that runs its own 127.0.0.1 upstream stubs. Without it, every
     * {@code gateway.services.*} URL is forced to {@link #UNREACHABLE_SERVICE_URL}.
     */
    public static final String DOWNSTREAM_STUBS_PROPERTY = "test-support.downstream-stubs";

    /** Every upstream the gateway routes to ({@code gateway.services.<name>}). */
    static final List<String> UPSTREAMS =
            List.of("auth", "job", "candidate", "application", "document", "interview", "offer", "ai", "audit", "legacy");

    static final String SERVICES_PREFIX = "gateway.services.";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> overrides = new HashMap<>();

        if (!"true".equals(environment.getProperty(DOWNSTREAM_STUBS_PROPERTY))) {
            for (String upstream : UPSTREAMS) {
                overrides.put(SERVICES_PREFIX + upstream, UNREACHABLE_SERVICE_URL);
            }
        }
        // With DNS lookup the Eureka client ignores eureka.client.service-url and resolves its
        // registries from DNS TXT records, so no test may use it, with or without the Eureka stub.
        overrides.put("eureka.client.use-dns-for-fetching-service-urls", "false");
        // Only a test with its own 127.0.0.1 registry stub may leave Eureka to its configuration;
        // TestIsolationGuard then requires every registry zone to be that stub.
        if (!"true".equals(environment.getProperty(EUREKA_STUB_PROPERTY))) {
            overrides.put("eureka.client.enabled", "false");
            overrides.put("eureka.client.service-url.defaultZone", UNREACHABLE_EUREKA_URL);
            overrides.put("gateway.discovery.enabled", "false");
        }

        environment.getPropertySources().addFirst(new MapPropertySource("testIsolation", overrides));
    }

    @Override
    public int getOrder() {
        // Run after config data has been loaded so the overrides win.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
