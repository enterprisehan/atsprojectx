package com.handigital.talenthiring.apigateway.support;

import com.handigital.talenthiring.apigateway.discovery.DiscoveryRoutingProperties;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Test-only final-value guard, registered through
 * {@code src/test/resources/META-INF/spring.factories}.
 *
 * <p>{@link TestIsolation} forces safe defaults, but as an
 * {@code EnvironmentPostProcessor} it never sees property sources added later,
 * such as {@code @DynamicPropertySource} values. This initializer re-checks the
 * final values from a {@link BeanFactoryPostProcessor}: once every property
 * source is in place, and strictly before any singleton bean (the Eureka client,
 * the routes) is created. Values are read with {@link Binder}, as Spring Boot
 * and Spring Cloud read them, so every relaxed spelling counts.
 *
 * <ul>
 *   <li>{@code eureka.client.use-dns-for-fetching-service-urls}: false, always.</li>
 *   <li>Without {@code test-support.eureka-stub=true}: {@code eureka.client.enabled}
 *       exactly {@code false} (Spring Cloud starts the client for any other value),
 *       every registry zone the discard port, {@code gateway.discovery.enabled} false.
 *       With it: every registry zone a 127.0.0.1 stub and, with discovery routing on,
 *       every allowlisted instance a 127.0.0.1 stub off the local stack's ports.</li>
 *   <li>Without {@code test-support.downstream-stubs=true}: every
 *       {@code gateway.services.*} URL the discard port. With it: a 127.0.0.1 stub,
 *       never on a port the local stack uses (a developer's real service also
 *       listens on 127.0.0.1).</li>
 * </ul>
 * The two opt-ins are independent. Messages never repeat a value.
 */
public class TestIsolationGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    static final String EUREKA_ENABLED = "eureka.client.enabled";
    static final String EUREKA_SERVICE_URLS = "eureka.client.service-url";
    static final String EUREKA_USE_DNS = "eureka.client.use-dns-for-fetching-service-urls";
    static final String DISCOVERY_ENABLED = "gateway.discovery.enabled";
    static final String SERVICES = "gateway.services";
    static final String DISCOVERY_ROUTES = "gateway.discovery.routes";

    /**
     * Ports the local stack listens on (services, gateway and its management port,
     * registry, legacy API, Vite, and the host mappings of PostgreSQL, Mailpit and
     * the registry). A loopback stub never gets one of these: the OS hands out
     * ephemeral ports far above them.
     */
    static final Set<Integer> LOCAL_STACK_PORTS = Set.of(
            5173, 8000, 8080, 8081, 8082, 8083, 8084, 8085, 8086, 8087, 8088, 8089, 8090, 8091,
            8761, 15432, 18025, 18761);

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        context.addBeanFactoryPostProcessor((BeanFactoryPostProcessor) beanFactory -> check(environment));
    }

    /** Fails unless every final value is safely isolated. Never shows a value. */
    static void check(ConfigurableEnvironment environment) {
        Binder binder = Binder.get(environment);
        checkEureka(environment, binder);
        checkUpstreams(environment, binder);
    }

    // -------------------------------------------------------------------- Eureka

    private static void checkEureka(ConfigurableEnvironment environment, Binder binder) {
        boolean optIn = "true".equals(environment.getProperty(TestIsolation.EUREKA_STUB_PROPERTY));

        Boolean useDns = bindBoolean(binder, EUREKA_USE_DNS);
        if (!Boolean.FALSE.equals(useDns)) {
            throw new IllegalStateException(EUREKA_USE_DNS + " must be false in a test context, with or "
                    + "without " + TestIsolation.EUREKA_STUB_PROPERTY + "=true: with DNS lookup the Eureka "
                    + "client ignores " + EUREKA_SERVICE_URLS + " and resolves its registries from DNS. "
                    + "The value is not shown.");
        }

        Map<String, String> zones = bindMap(binder, EUREKA_SERVICE_URLS);
        if (optIn) {
            if (zones.isEmpty()) {
                throw new IllegalStateException(EUREKA_SERVICE_URLS + " is empty although "
                        + TestIsolation.EUREKA_STUB_PROPERTY + "=true; point it at a 127.0.0.1 stub.");
            }
            zones.forEach((zone, url) -> LoopbackUrls.requireLoopbackStubUrl(EUREKA_SERVICE_URLS + "." + zone, url));
            if (Boolean.TRUE.equals(bindBoolean(binder, DISCOVERY_ENABLED))) {
                checkDiscoveryAllowlist(binder);
            }
            return;
        }

        Boolean enabled = bindBoolean(binder, EUREKA_ENABLED);
        String raw = bindString(binder, EUREKA_ENABLED);
        if (!Boolean.FALSE.equals(enabled) || !"false".equalsIgnoreCase(raw)) {
            throw new IllegalStateException(EUREKA_ENABLED + " must be false without "
                    + TestIsolation.EUREKA_STUB_PROPERTY + "=true (Spring Cloud starts the Eureka client "
                    + "for any other value); only an in-process 127.0.0.1 stub may enable Eureka. "
                    + "The value is not shown.");
        }
        zones.forEach((zone, url) -> {
            if (!TestIsolation.UNREACHABLE_EUREKA_URL.equals(url)) {
                throw new IllegalStateException(EUREKA_SERVICE_URLS + "." + zone + " was changed after test "
                        + "isolation without " + TestIsolation.EUREKA_STUB_PROPERTY
                        + "=true; point it at a 127.0.0.1 stub and opt in. The value is not shown.");
            }
        });
        if (!Boolean.FALSE.equals(bindBoolean(binder, DISCOVERY_ENABLED))) {
            throw new IllegalStateException(DISCOVERY_ENABLED + " must be false without "
                    + TestIsolation.EUREKA_STUB_PROPERTY + "=true; discovery routing needs a 127.0.0.1 "
                    + "registry stub. The value is not shown.");
        }
    }

    /**
     * With discovery routing on, the allowlist decides where requests may go, so
     * every entry must be a 127.0.0.1 stub as well (application.yaml's defaults
     * name the Compose hosts and the stack's ports).
     */
    private static void checkDiscoveryAllowlist(Binder binder) {
        Map<String, DiscoveryRoutingProperties.Route> routes;
        try {
            // Bound exactly as the application binds it.
            routes = binder.bind(DISCOVERY_ROUTES, Bindable.mapOf(String.class, DiscoveryRoutingProperties.Route.class))
                    .orElse(Map.of());
        } catch (BindException e) {
            throw new IllegalStateException(DISCOVERY_ROUTES + " could not be read in a test context; refusing to start.");
        }
        routes.forEach((route, rule) -> {
            String property = DISCOVERY_ROUTES + "." + route + ".instances";
            for (String entry : rule.instances() == null ? List.<String>of() : rule.instances()) {
                String url = "http://" + entry;
                LoopbackUrls.requireLoopbackStubUrl(property, url);
                if (LOCAL_STACK_PORTS.contains(URI.create(url).getPort())) {
                    throw new IllegalStateException(property + " allowlists a port the local stack listens on; a "
                            + "real service may be running there. The value is not shown.");
                }
            }
        });
    }

    // ----------------------------------------------------------------- upstreams

    private static void checkUpstreams(ConfigurableEnvironment environment, Binder binder) {
        boolean optIn = "true".equals(environment.getProperty(TestIsolation.DOWNSTREAM_STUBS_PROPERTY));
        Map<String, String> upstreams = bindMap(binder, SERVICES);
        for (String name : TestIsolation.UPSTREAMS) {
            if (!upstreams.containsKey(name)) {
                throw new IllegalStateException(SERVICES + "." + name + " is not set in a test context.");
            }
        }
        upstreams.forEach((name, url) -> {
            String property = SERVICES + "." + name;
            if (!optIn) {
                if (!TestIsolation.UNREACHABLE_SERVICE_URL.equals(url)) {
                    throw new IllegalStateException(property + " was changed after test isolation (for example "
                            + "by @DynamicPropertySource) without " + TestIsolation.DOWNSTREAM_STUBS_PROPERTY
                            + "=true; point it at a 127.0.0.1 stub and opt in. The value is not shown.");
                }
                return;
            }
            LoopbackUrls.requireLoopbackStubUrl(property, url);
            if (LOCAL_STACK_PORTS.contains(URI.create(url).getPort())) {
                throw new IllegalStateException(property + " uses a port the local stack listens on; a real "
                        + "service may be running there. Use the stub's ephemeral port. The value is not shown.");
            }
        });
    }

    // ------------------------------------------------------------------- helpers

    private static Boolean bindBoolean(Binder binder, String property) {
        try {
            return binder.bind(property, Boolean.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(property + " has a value that is not a boolean; refusing to start. "
                    + "The value is not shown.");
        }
    }

    private static String bindString(Binder binder, String property) {
        try {
            return binder.bind(property, String.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(property + " could not be read in a test context; refusing to start.");
        }
    }

    private static Map<String, String> bindMap(Binder binder, String property) {
        try {
            return binder.bind(property, Bindable.mapOf(String.class, String.class)).orElse(Map.of());
        } catch (BindException e) {
            throw new IllegalStateException(property + " could not be read in a test context; refusing to start.");
        }
    }
}
