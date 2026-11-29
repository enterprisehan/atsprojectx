package com.handigital.talenthiring.offerservice.testsupport;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Map;

/**
 * Test-only final-value guard for test isolation in offer-service, registered through
 * {@code src/test/resources/META-INF/spring.factories}.
 *
 * <p>{@link TestDatabaseIsolation} forces safe test defaults, but it runs as an
 * {@code EnvironmentPostProcessor}: property sources added later, such as
 * {@code @DynamicPropertySource} values, sit above it and are never seen by it. This
 * initializer re-checks the final values from a {@link BeanFactoryPostProcessor}, which runs
 * once every property source is in place and strictly before any singleton bean (the Hikari
 * DataSource, Flyway, the downstream RestClients, the relay schedulers) is created or the Eureka
 * client starts.
 *
 * <p>Values are read the way the application reads them:
 * <ul>
 *   <li>Database and Eureka settings are bound by Spring Boot through relaxed binding, so they
 *   are read with {@link Binder} ({@code spring.datasource.hikari.jdbcUrl},
 *   {@code SPRING_DATASOURCE_HIKARI_JDBCURL} and {@code spring.datasource.hikari.jdbc-url} are
 *   one property).</li>
 *   <li>The downstream base URLs are injected with {@code @Value}, so they are read with
 *   {@code getProperty}, which is exactly what {@code @Value} resolves.</li>
 * </ul>
 *
 * <p>Guarded:
 * <ul>
 *   <li>{@code spring.datasource.url}: required, and an isolated test database
 *   ({@code jdbc:tc:} or {@code jdbc:h2:mem:}); the driver must match it.</li>
 *   <li>{@code spring.datasource.hikari.jdbc-url} (applied to the pool after Boot creates it)
 *   and {@code spring.flyway.url} (Flyway's own connection): absent, or isolated.</li>
 *   <li>{@code spring.datasource.jndi-name}, {@code spring.datasource.hikari.data-source-class-name}
 *   and {@code spring.datasource.hikari.data-source-properties}: alternative connection targets,
 *   never allowed.</li>
 *   <li>Eureka: without {@code test-support.eureka-stub=true} {@code eureka.client.enabled} must be
 *   exactly {@code false} and every registry URL the discard port; with it, every registry URL must be
 *   a loopback stub. {@code eureka.client.use-dns-for-fetching-service-urls} must be false either way.</li>
 *   <li>The four downstream base URLs this service calls: without
 *   {@code test-support.downstream-stubs=true} they must be the discard port; with it, loopback
 *   stubs. The two opt-ins are independent.</li>
 *   <li>{@code auth-service}, {@code document-service} and {@code interview-service} base URLs:
 *   the discard port in every mode (this service does not call them).</li>
 *   <li>{@code offer.outbox.relay.enabled} and {@code offer.notification-outbox.relay.enabled}: each
 *   must be a valid boolean whose raw value is exactly {@code false}; tests drive the relays directly.</li>
 * </ul>
 */
public class TestIsolationGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    static final String DATASOURCE_URL = "spring.datasource.url";
    static final String DATASOURCE_DRIVER = "spring.datasource.driver-class-name";
    static final String HIKARI_JDBC_URL = "spring.datasource.hikari.jdbc-url";
    static final String FLYWAY_URL = "spring.flyway.url";
    static final String DATASOURCE_JNDI_NAME = "spring.datasource.jndi-name";
    static final String HIKARI_DATA_SOURCE_CLASS_NAME = "spring.datasource.hikari.data-source-class-name";
    static final String HIKARI_DATA_SOURCE_PROPERTIES = "spring.datasource.hikari.data-source-properties";
    static final String EUREKA_ENABLED = "eureka.client.enabled";
    static final String EUREKA_SERVICE_URLS = "eureka.client.service-url";
    static final String EUREKA_USE_DNS = "eureka.client.use-dns-for-fetching-service-urls";
    static final String OUTBOX_RELAY_ENABLED = "offer.outbox.relay.enabled";
    static final String NOTIFICATION_RELAY_ENABLED = "offer.notification-outbox.relay.enabled";

    private static final String TESTCONTAINERS_DRIVER = "org.testcontainers.jdbc.ContainerDatabaseDriver";
    private static final String H2_DRIVER = "org.h2.Driver";

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        context.addBeanFactoryPostProcessor((BeanFactoryPostProcessor) beanFactory -> check(environment));
    }

    /** Fails unless every final value is safely isolated. Never shows credentials. */
    static void check(ConfigurableEnvironment environment) {
        Binder binder = Binder.get(environment);
        checkDatabase(binder);
        checkEureka(environment, binder);
        checkDownstreamUrls(environment);
        checkRelays(binder);
    }

    // ------------------------------------------------------------------ database

    private static void checkDatabase(Binder binder) {
        String url = bindString(binder, DATASOURCE_URL);
        if (url == null || url.isBlank() || !TestDatabaseIsolation.isIsolated(url)) {
            throw new IllegalStateException("Refusing to start a test context against a non-test database: "
                    + DATASOURCE_URL + " = " + sanitizeUrl(url)
                    + "; must be an isolated Testcontainers (jdbc:tc:) or in-memory H2 (jdbc:h2:mem:) database.");
        }

        String driver = bindString(binder, DATASOURCE_DRIVER);
        if (driver != null && !driver.isBlank() && !driver.equals(expectedDriver(url))) {
            throw new IllegalStateException(DATASOURCE_DRIVER + " was configured as " + driver
                    + ", which is incompatible with the isolated test database.");
        }

        requireAbsentOrIsolated(binder, HIKARI_JDBC_URL,
                "it is applied to the connection pool after Spring Boot creates it, overriding " + DATASOURCE_URL);
        requireAbsentOrIsolated(binder, FLYWAY_URL,
                "Flyway opens its own connection there and migrates that database");

        for (String alternative : new String[] {DATASOURCE_JNDI_NAME, HIKARI_DATA_SOURCE_CLASS_NAME}) {
            String value = bindString(binder, alternative);
            if (value != null && !value.isBlank()) {
                throw new IllegalStateException(alternative + " is set in a test context; it would connect "
                        + "somewhere other than the isolated test database. The value is not shown.");
            }
        }
        Map<String, String> dataSourceProperties = binder
                .bind(HIKARI_DATA_SOURCE_PROPERTIES, Bindable.mapOf(String.class, String.class))
                .orElse(Map.of());
        if (!dataSourceProperties.isEmpty()) {
            throw new IllegalStateException(HIKARI_DATA_SOURCE_PROPERTIES + " is set in a test context; it can "
                    + "point the connection pool at another database. The values are not shown.");
        }
    }

    private static String expectedDriver(String isolatedUrl) {
        return isolatedUrl.startsWith("jdbc:tc:") ? TESTCONTAINERS_DRIVER : H2_DRIVER;
    }

    private static void requireAbsentOrIsolated(Binder binder, String property, String why) {
        String url = bindString(binder, property);
        if (url != null && !TestDatabaseIsolation.isIsolated(url)) {
            throw new IllegalStateException("Refusing to start a test context: " + property + " = "
                    + sanitizeUrl(url) + " is not an isolated test database (" + why
                    + "); remove it or use jdbc:tc: / jdbc:h2:mem:.");
        }
    }

    // -------------------------------------------------------------------- Eureka

    /**
     * Spring Cloud's {@code EurekaClientAutoConfiguration} is
     * {@code @ConditionalOnProperty(value = "eureka.client.enabled", matchIfMissing = true)}: the
     * client starts for every value except {@code false} (in any case), including {@code off},
     * {@code no}, {@code 0} and blank, which bind as false. Without the opt-in the flag must
     * therefore be a valid boolean whose raw value is exactly {@code false}.
     *
     * <p>{@code eureka.client.use-dns-for-fetching-service-urls} is bound onto a boolean of
     * {@code EurekaClientConfigBean}; when true, Eureka's {@code ConfigClusterResolver} resolves the
     * registries from DNS and never reads {@code eureka.client.service-url}. It must bind as false
     * in every test context, opt-in or not.
     */
    private static void checkEureka(ConfigurableEnvironment environment, Binder binder) {
        boolean optIn = "true".equals(environment.getProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY));
        Boolean enabled;
        try {
            enabled = binder.bind(EUREKA_ENABLED, Boolean.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(EUREKA_ENABLED + " has a value that is not a boolean; only an "
                    + "in-process 127.0.0.1 stub (with " + TestDatabaseIsolation.EUREKA_STUB_PROPERTY
                    + "=true) may enable Eureka. The value is not shown.");
        }
        Map<String, String> zones;
        try {
            zones = binder.bind(EUREKA_SERVICE_URLS, Bindable.mapOf(String.class, String.class)).orElse(Map.of());
        } catch (BindException e) {
            throw new IllegalStateException(EUREKA_SERVICE_URLS + " could not be read in a test context; "
                    + "refusing to start.");
        }
        Boolean useDns;
        try {
            useDns = binder.bind(EUREKA_USE_DNS, Boolean.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(EUREKA_USE_DNS + " has a value that is not a boolean; "
                    + "refusing to start. The value is not shown.");
        }
        if (!Boolean.FALSE.equals(useDns)) {
            throw new IllegalStateException(EUREKA_USE_DNS + " must be false in a test context, with or "
                    + "without " + TestDatabaseIsolation.EUREKA_STUB_PROPERTY + "=true: with DNS lookup the Eureka "
                    + "client ignores " + EUREKA_SERVICE_URLS + " and resolves its registries from DNS. "
                    + "The value is not shown.");
        }

        if (optIn) {
            if (zones.isEmpty()) {
                throw new IllegalStateException(EUREKA_SERVICE_URLS + " is empty although "
                        + TestDatabaseIsolation.EUREKA_STUB_PROPERTY + "=true; point it at a 127.0.0.1 stub.");
            }
            zones.forEach((zone, url) -> LoopbackUrls.requireLoopbackStubUrl(EUREKA_SERVICE_URLS + "." + zone, url));
            return;
        }

        String raw = bindString(binder, EUREKA_ENABLED);
        if (!Boolean.FALSE.equals(enabled) || !"false".equalsIgnoreCase(raw)) {
            throw new IllegalStateException(EUREKA_ENABLED + " must be false without "
                    + TestDatabaseIsolation.EUREKA_STUB_PROPERTY + "=true (Spring Cloud starts the Eureka client "
                    + "for any other value); only an in-process 127.0.0.1 stub may enable Eureka. "
                    + "The value is not shown.");
        }
        zones.forEach((zone, url) -> {
            if (!TestDatabaseIsolation.UNREACHABLE_EUREKA_URL.equals(url)) {
                throw new IllegalStateException(EUREKA_SERVICE_URLS + "." + zone + " was changed after test "
                        + "isolation without " + TestDatabaseIsolation.EUREKA_STUB_PROPERTY
                        + "=true; point it at a 127.0.0.1 stub and opt in. The value is not shown.");
            }
        });
    }

    // ---------------------------------------------------------------- downstream

    private static void checkDownstreamUrls(ConfigurableEnvironment environment) {
        boolean optIn = "true".equals(environment.getProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY));
        for (String property : TestDatabaseIsolation.DOWNSTREAM_BASE_URLS) {
            String url = environment.getProperty(property);
            if (optIn) {
                LoopbackUrls.requireLoopbackStubUrl(property, url);
            } else if (!TestDatabaseIsolation.UNREACHABLE_SERVICE_URL.equals(url)) {
                throw new IllegalStateException(property + " was changed after test isolation (for example by "
                        + "@DynamicPropertySource) without " + TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY
                        + "=true; point it at a 127.0.0.1 stub and opt in. The value is not shown.");
            }
        }
        for (String property : TestDatabaseIsolation.ALWAYS_UNREACHABLE_BASE_URLS) {
            if (!TestDatabaseIsolation.UNREACHABLE_SERVICE_URL.equals(environment.getProperty(property))) {
                throw new IllegalStateException(property + " was changed after test isolation; offer-service "
                        + "does not call it, so it stays on the discard port in every test context. "
                        + "The value is not shown.");
            }
        }
    }

    // -------------------------------------------------------------------- relays

    /**
     * Each relay's scheduler is {@code @ConditionalOnProperty(havingValue = "true")} and its
     * properties bind {@code enabled} as a boolean, so the flag must be a valid boolean whose raw
     * value is exactly {@code false}: tests drive the relays directly, never on a schedule.
     */
    private static void checkRelays(Binder binder) {
        for (String property : new String[] {OUTBOX_RELAY_ENABLED, NOTIFICATION_RELAY_ENABLED}) {
            Boolean enabled;
            try {
                enabled = binder.bind(property, Boolean.class).orElse(null);
            } catch (BindException e) {
                throw new IllegalStateException(property + " has a value that is not a boolean; refusing to start. "
                        + "The value is not shown.");
            }
            if (!Boolean.FALSE.equals(enabled) || !"false".equalsIgnoreCase(bindString(binder, property))) {
                throw new IllegalStateException(property + " must be false in a test context; background "
                        + "relays are forbidden because tests drive them directly. The value is not shown.");
            }
        }
    }

    // ------------------------------------------------------------------- helpers

    /** Binds like Spring Boot does; a value that cannot be bound as text fails closed. */
    private static String bindString(Binder binder, String property) {
        try {
            return binder.bind(property, String.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(property + " could not be read in a test context; refusing to start.");
        }
    }

    /** Hides user-info and the query string (where credentials can live). */
    static String sanitizeUrl(String url) {
        if (url == null) {
            return "null";
        }
        int queryIndex = url.indexOf('?');
        String base = queryIndex >= 0 ? url.substring(0, queryIndex) : url;
        int semicolonIndex = base.indexOf(';');
        base = semicolonIndex >= 0 ? base.substring(0, semicolonIndex) : base;
        return base.replaceAll("//[^@/]+@", "//@");
    }
}
