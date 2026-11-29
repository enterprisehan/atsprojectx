package com.handigital.talenthiring.apigateway.support;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Runs a {@link GatewayIntegrationTest} with discovery-based routing on, so
 * the same routing and security tests prove the same behaviour in both modes.
 * Annotate an empty subclass of an existing test class with it.
 *
 * <p>The Eureka client reads a shared 127.0.0.1 {@link EurekaStub} that lists
 * every Java route's {@link StubUpstream} under the route's real service ID
 * (the application.yaml defaults: auth-service, job-service, ...), and each
 * route's allowlist is exactly its own stub's {@code 127.0.0.1:<port>}. A
 * request therefore reaches the right stub only by resolving the right service
 * ID and passing the allowlist. The Java routes' static URLs are pointed at the
 * discard port, so nothing can pass through a static fallback. The legacy stub
 * is not registered: the legacy route keeps its static URL.
 *
 * <p>The opt-in and the switches are test properties (seen by
 * {@link TestIsolation}); the ports, the zone and the random reader password are
 * added by {@link Initializer}, above every other source, and checked by
 * {@link TestIsolationGuard}. All classes with this annotation and no other
 * configuration of their own share one Spring context.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Inherited
@TestPropertySource(properties = {
        TestIsolation.EUREKA_STUB_PROPERTY + "=true",
        "eureka.client.enabled=true",
        "gateway.discovery.enabled=true",
        "eureka-registry.username=" + DiscoveryMode.USERNAME
})
@ContextConfiguration(initializers = DiscoveryMode.Initializer.class)
public @interface DiscoveryMode {

    String USERNAME = "test-registry-reader";

    /** Route ID to the service ID it resolves, as in application.yaml. */
    Map<String, String> SERVICE_IDS = Map.of(
            "auth", "auth-service", "job", "job-service", "candidate", "candidate-service",
            "application", "application-service", "document", "document-service",
            "interview", "interview-service", "offer", "offer-service", "audit", "audit-service");

    final class Initializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

        /** Random per run: no password is written in the repository. */
        private static final String PASSWORD = "pw-" + UUID.randomUUID();
        private static final EurekaStub REGISTRY = startRegistry();

        private static EurekaStub startRegistry() {
            EurekaStub registry = EurekaStub.start(USERNAME, PASSWORD);
            registry.registry(upstreams().entrySet().stream()
                    .map(route -> EurekaStub.Instance.up(SERVICE_IDS.get(route.getKey()),
                            LoopbackUrls.LOOPBACK_HOST, route.getValue().port()))
                    .toList());
            return registry;
        }

        /** The Java routes' stubs (GatewayIntegrationTest's), by route ID. */
        static Map<String, StubUpstream> upstreams() {
            return Map.of(
                    "auth", GatewayIntegrationTest.AUTH, "job", GatewayIntegrationTest.JOB,
                    "candidate", GatewayIntegrationTest.CANDIDATE, "application", GatewayIntegrationTest.APPLICATION,
                    "document", GatewayIntegrationTest.DOCUMENT, "interview", GatewayIntegrationTest.INTERVIEW,
                    "offer", GatewayIntegrationTest.OFFER,
                    "audit", GatewayIntegrationTest.AUDIT);
        }

        @Override
        public void initialize(ConfigurableApplicationContext context) {
            Map<String, Object> properties = new HashMap<>();
            properties.put("eureka.client.service-url.defaultZone", REGISTRY.zoneUrl());
            properties.put("eureka-registry.password", PASSWORD);
            upstreams().forEach((route, upstream) -> {
                properties.put("gateway.discovery.routes." + route + ".instances",
                        LoopbackUrls.LOOPBACK_HOST + ":" + upstream.port());
                // The Java routes' static URLs point nowhere: a request can reach a stub only
                // through the registry, so a test cannot pass on a silent static fallback.
                properties.put(TestIsolation.SERVICES_PREFIX + route, TestIsolation.UNREACHABLE_SERVICE_URL);
            });
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("discoveryMode", properties));
        }
    }
}
