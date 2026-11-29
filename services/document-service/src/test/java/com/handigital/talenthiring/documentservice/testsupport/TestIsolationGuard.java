package com.handigital.talenthiring.documentservice.testsupport;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.Map;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Test-only final-value guard for test isolation in document-service,
 * registered through {@code src/test/resources/META-INF/spring.factories}.
 *
 * <p>{@link TestDatabaseIsolation} forces safe test defaults, but it runs as an
 * {@code EnvironmentPostProcessor}: property sources added later, such as
 * {@code @DynamicPropertySource} values, sit above it and are never seen by it.
 *
 * <p>This initializer re-checks the final values from a {@link BeanFactoryPostProcessor},
 * which runs once every property source (including dynamic test properties) is in place
 * and strictly before any singleton bean (Hikari DataSource, Flyway, DocumentStorageProvider, etc.)
 * is instantiated or any {@code SmartLifecycle} thread (Eureka) starts.
 *
 * <p>Guarded properties:
 * <ul>
 *   <li>{@code spring.datasource.url}: must be an isolated test database ({@code jdbc:tc:} or {@code jdbc:h2:mem:}).</li>
 *   <li>{@code spring.datasource.driver-class-name}: must not be swapped to an incompatible non-test driver.</li>
 *   <li>{@code eureka.client.enabled} and every {@code eureka.client.service-url.*} zone, read with Binder: without {@code test-support.eureka-stub=true}, the flag must be exactly {@code false} and every zone the discard port; with it, every zone must be a loopback stub. {@code eureka.client.use-dns-for-fetching-service-urls} must be false either way.</li>
 *   <li>Downstream base URLs: document-service makes no outbound HTTP calls, but any configured downstream stub URL must be a loopback stub.</li>
 *   <li>{@code document.storage.local.root-dir}: must be an absolute path that resolves, through any links, to a strict descendant of the real OS temporary directory.</li>
 * </ul>
 */
public class TestIsolationGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    public static final String STORAGE_ROOT_PROPERTY = "document.storage.local.root-dir";
    private static final String EUREKA_ENABLED_PROPERTY = "eureka.client.enabled";
    private static final String EUREKA_SERVICE_URLS = "eureka.client.service-url";
    private static final String EUREKA_USE_DNS_PROPERTY = "eureka.client.use-dns-for-fetching-service-urls";

    static final String DATASOURCE_URL = "spring.datasource.url";
    static final String DATASOURCE_DRIVER = "spring.datasource.driver-class-name";
    static final String HIKARI_JDBC_URL = "spring.datasource.hikari.jdbc-url";
    static final String FLYWAY_URL = "spring.flyway.url";
    static final String DATASOURCE_JNDI_NAME = "spring.datasource.jndi-name";
    static final String HIKARI_DATA_SOURCE_CLASS_NAME = "spring.datasource.hikari.data-source-class-name";
    static final String HIKARI_DATA_SOURCE_PROPERTIES = "spring.datasource.hikari.data-source-properties";
    private static final String TESTCONTAINERS_DRIVER = "org.testcontainers.jdbc.ContainerDatabaseDriver";
    private static final String H2_DRIVER = "org.h2.Driver";

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        context.addBeanFactoryPostProcessor((BeanFactoryPostProcessor) beanFactory -> check(environment));
    }

    /** Fails unless all sensitive final properties are safely isolated. Never leaks credentials. */
    static void check(ConfigurableEnvironment environment) {
        Binder binder = Binder.get(environment);
        checkDatabase(binder);
        checkEureka(environment, binder);
        checkDownstreamUrls(environment);
        checkStorage(environment);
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

    /** Binds like Spring Boot does; a value that cannot be bound as text fails closed. */
    private static String bindString(Binder binder, String property) {
        try {
            return binder.bind(property, String.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(property + " could not be read in a test context; refusing to start.");
        }
    }

    /**
     * Eureka settings are bound through relaxed binding, so they are read with {@link Binder}:
     * {@code eureka.client.serviceUrl.defaultZone} and {@code eureka.client.service-url.defaultZone}
     * are one property, and every registry zone is checked, not only {@code defaultZone}.
     *
     * <p>Spring Cloud's {@code EurekaClientAutoConfiguration} is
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
            enabled = binder.bind(EUREKA_ENABLED_PROPERTY, Boolean.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(EUREKA_ENABLED_PROPERTY + " has a value that is not a boolean; "
                    + "refusing to start. The value is not shown.");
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
            useDns = binder.bind(EUREKA_USE_DNS_PROPERTY, Boolean.class).orElse(null);
        } catch (BindException e) {
            throw new IllegalStateException(EUREKA_USE_DNS_PROPERTY + " has a value that is not a boolean; "
                    + "refusing to start. The value is not shown.");
        }
        if (!Boolean.FALSE.equals(useDns)) {
            throw new IllegalStateException(EUREKA_USE_DNS_PROPERTY + " must be false in a test context, with or "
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

        String raw = bindString(binder, EUREKA_ENABLED_PROPERTY);
        if (!Boolean.FALSE.equals(enabled) || !"false".equalsIgnoreCase(raw)) {
            throw new IllegalStateException(EUREKA_ENABLED_PROPERTY + " must be false without "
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

    private static void checkDownstreamUrls(ConfigurableEnvironment environment) {
        boolean optIn = "true".equals(environment.getProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY));
        for (String property : TestDatabaseIsolation.DOWNSTREAM_BASE_URLS) {
            String url = environment.getProperty(property);
            if (optIn) {
                if (url != null && !TestDatabaseIsolation.UNREACHABLE_SERVICE_URL.equals(url)) {
                    LoopbackUrls.requireLoopbackStubUrl(property, url);
                }
            } else if (!TestDatabaseIsolation.UNREACHABLE_SERVICE_URL.equals(url)) {
                throw new IllegalStateException(property + " was changed after test isolation (for example by "
                        + "@DynamicPropertySource) without " + TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY
                        + "=true; point it at a 127.0.0.1 stub and opt in. The value is not shown.");
            }
        }
    }

    /**
     * The storage root must resolve, on the real filesystem, to a strict descendant of the
     * real OS temporary directory. Only resolved paths decide: a symlink or junction inside
     * temp that points elsewhere is judged by where it points, and an alias of temp (a
     * symlinked temp directory, a Windows junction or 8.3 short name) by what it resolves
     * to. Every failure is fail-closed, and no message shows the configured path.
     */
    private static void checkStorage(ConfigurableEnvironment environment) {
        String configured = environment.getProperty(STORAGE_ROOT_PROPERTY);
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException(STORAGE_ROOT_PROPERTY + " was missing or blank in test context; "
                    + "must be an isolated child directory within the OS temporary directory.");
        }
        Path destination = resolveDestination(configured);
        Path realTemp = realTempDirectory();
        if (!destination.startsWith(realTemp) || destination.equals(realTemp)) {
            throw new IllegalStateException(STORAGE_ROOT_PROPERTY + " was not strictly inside the OS temporary "
                    + "directory once resolved; tests must use an isolated temporary storage directory. "
                    + "The path is not shown.");
        }
    }

    /** {@code java.io.tmpdir} with every link and alias resolved; fails closed if it cannot be resolved. */
    static Path realTempDirectory() {
        String tmp = System.getProperty("java.io.tmpdir");
        if (tmp == null || tmp.isBlank()) {
            throw new IllegalStateException("java.io.tmpdir is not set; cannot verify " + STORAGE_ROOT_PROPERTY + ".");
        }
        try {
            return Paths.get(tmp).toAbsolutePath().toRealPath();
        } catch (InvalidPathException | IOException | SecurityException e) {
            throw new IllegalStateException("java.io.tmpdir could not be resolved to a real directory; cannot verify "
                    + STORAGE_ROOT_PROPERTY + ".");
        }
    }

    /**
     * Where the configured storage root really points. The configured path must be absolute
     * (never resolved against the working directory). It is normalized the same way
     * FileSystemDocumentStorageProvider normalizes it; its nearest existing ancestor (a link
     * counts as existing, so a dangling one is not skipped) is resolved with toRealPath(),
     * and the remaining not-yet-created segments are appended to that real path.
     */
    static Path resolveDestination(String configured) {
        Path path;
        try {
            path = Paths.get(configured);
        } catch (InvalidPathException e) {
            throw storageFailure("was not a valid path");
        }
        if (!path.isAbsolute()) {
            throw storageFailure("must be an absolute path (relative paths are never resolved against the "
                    + "working directory)");
        }
        Path normalized = path.normalize();

        Path ancestor = normalized;
        while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            ancestor = ancestor.getParent();
        }
        if (ancestor == null) {
            throw storageFailure("has no existing ancestor directory");
        }

        Path realAncestor;
        try {
            realAncestor = ancestor.toRealPath();
        } catch (IOException | SecurityException e) {
            throw storageFailure("could not be resolved (dangling link or I/O error)");
        }
        if (!Files.isDirectory(realAncestor)) {
            throw storageFailure("does not resolve to a directory");
        }
        if (ancestor.equals(normalized)) {
            return realAncestor;
        }
        Path remainder = ancestor.relativize(normalized);
        for (Path segment : remainder) {
            String name = segment.toString();
            if (name.isEmpty() || name.equals(".") || name.equals("..")) {
                throw storageFailure("could not be resolved unambiguously");
            }
        }
        return realAncestor.resolve(remainder.toString());
    }

    private static IllegalStateException storageFailure(String reason) {
        return new IllegalStateException(STORAGE_ROOT_PROPERTY + " " + reason + "; must be an isolated child "
                + "directory within the OS temporary directory. The path is not shown.");
    }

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
