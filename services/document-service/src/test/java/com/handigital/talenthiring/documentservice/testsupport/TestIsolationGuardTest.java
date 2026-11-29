package com.handigital.talenthiring.documentservice.testsupport;

import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.boot.context.properties.bind.Binder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;

import java.util.HashMap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Proves that {@link TestIsolationGuard} enforces test isolation in document-service against
 * any property source that arrives after {@link TestDatabaseIsolation} (such as {@code @DynamicPropertySource}),
 * strictly before any singleton bean is instantiated.
 */
class TestIsolationGuardTest {

    private static final String EUREKA_OPT_IN = TestDatabaseIsolation.EUREKA_STUB_PROPERTY;
    private static final String EUREKA_ZONE = "eureka.client.service-url.defaultZone";
    private static final String EUREKA_ENABLED = "eureka.client.enabled";
    private static final String DATASOURCE_URL = "spring.datasource.url";
    private static final String DRIVER_CLASS = "spring.datasource.driver-class-name";
    private static final String STORAGE_ROOT = TestIsolationGuard.STORAGE_ROOT_PROPERTY;
    private static final String NOT_INSIDE_TEMP = "not strictly inside the OS temporary directory";

    private static final AtomicBoolean PROBE_CREATED = new AtomicBoolean();

    static class Probe {
        Probe() {
            PROBE_CREATED.set(true);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MinimalApplication {
        @Bean
        Probe probe() {
            return new Probe();
        }
    }

    @BeforeEach
    void resetProbe() {
        PROBE_CREATED.set(false);
    }

    // =========================================================================
    // Part 1: Real Spring Test Lifecycle (@SpringBootTest + @DynamicPropertySource)
    //
    // The fixtures below are not tests: they have no @Test methods and are not named
    // *Test, so no runner discovers them. TestContextManager boots each one exactly as
    // the Spring test framework would, @DynamicPropertySource included.
    // =========================================================================

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicDatasourceOverrideFixture {
        @DynamicPropertySource
        static void overrideDatasource(DynamicPropertyRegistry registry) {
            registry.add(DATASOURCE_URL, () -> "jdbc:postgresql://localhost:5432/evil_document_db");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicEurekaOverrideFixture {
        @DynamicPropertySource
        static void overrideEureka(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_ENABLED, () -> "true");
            registry.add(EUREKA_ZONE, () -> "http://discovery-server:8761/eureka/");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicStorageOverrideFixture {
        @DynamicPropertySource
        static void overrideStorage(DynamicPropertyRegistry registry) {
            registry.add(STORAGE_ROOT, () -> outsideTempPath().toString());
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicValidOptedInStubsFixture {
        @DynamicPropertySource
        static void validStubs(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_OPT_IN, () -> "true");
            registry.add(EUREKA_ENABLED, () -> "true");
            registry.add(EUREKA_ZONE, () -> "http://127.0.0.1:45680/eureka/");
        }
    }

    private static Throwable testContextFailure(Class<?> fixtureClass) {
        try {
            TestContextManager manager = new TestContextManager(fixtureClass);
            manager.prepareTestInstance(fixtureClass.getDeclaredConstructor().newInstance());
            return null;
        } catch (Throwable t) {
            return NestedExceptionUtils.getMostSpecificCause(t);
        }
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource with non-test DB is rejected before bean creation")
    void realLifecycle_dynamicDatasourceOverride_isRejectedBeforeBeanCreation() {
        Throwable cause = testContextFailure(DynamicDatasourceOverrideFixture.class);

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refusing to start a test context against a non-test database")
                .hasMessageContaining("jdbc:postgresql://localhost:5432/evil_document_db");
        assertThat(PROBE_CREATED).as("No bean may be created on rejected datasource").isFalse();
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource enabling Eureka without opt-in is rejected before bean creation")
    void realLifecycle_dynamicEurekaOverride_isRejectedBeforeBeanCreation() {
        Throwable cause = testContextFailure(DynamicEurekaOverrideFixture.class);

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EUREKA_ENABLED)
                .hasMessageContaining(EUREKA_OPT_IN);
        assertThat(PROBE_CREATED).as("No bean may be created on rejected Eureka config").isFalse();
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource moving the storage root outside temp is rejected before bean creation")
    void realLifecycle_dynamicStorageOverride_isRejectedBeforeBeanCreation() {
        Throwable cause = testContextFailure(DynamicStorageOverrideFixture.class);

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(STORAGE_ROOT)
                .hasMessageContaining(NOT_INSIDE_TEMP);
        assertThat(PROBE_CREATED).as("No bean may be created on rejected storage root").isFalse();
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource with valid loopback stub and opt-in succeeds")
    void realLifecycle_validOptedInStubs_succeedsAndCreatesBeans() throws Exception {
        TestContextManager manager = new TestContextManager(DynamicValidOptedInStubsFixture.class);
        manager.prepareTestInstance(new DynamicValidOptedInStubsFixture());

        assertThat(PROBE_CREATED).as("Beans must be created when Eureka stub is opted-in and loopback").isTrue();
    }

    // =========================================================================
    // Part 2: Programmatic GenericApplicationContext & Direct Checks
    // =========================================================================

    private static StandardEnvironment isolatedEnvironment(Map<String, Object> later) {
        StandardEnvironment environment = new StandardEnvironment();
        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());
        if (!later.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource("added-after-isolation", later));
        }
        return environment;
    }

    private static GenericApplicationContext context(Map<String, Object> later) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(isolatedEnvironment(later));
        new TestIsolationGuard().initialize(context);
        context.registerBean(Probe.class);
        return context;
    }

    private static Throwable refreshFailure(Map<String, Object> later) {
        try (GenericApplicationContext context = context(later)) {
            Throwable failure = catchThrowable(context::refresh);
            assertThat(failure).as("refresh must fail").isNotNull();
            return NestedExceptionUtils.getMostSpecificCause(failure);
        }
    }

    private static void assertRefreshes(Map<String, Object> later) {
        try (GenericApplicationContext context = context(later)) {
            assertThatCode(context::refresh).doesNotThrowAnyException();
        }
        assertThat(PROBE_CREATED).isTrue();
    }

    @Test
    void isolationDefaults_testcontainersDatasourceAndGeneratedStorageRoot_refresh() {
        String generatedRoot = isolatedEnvironment(Map.of()).getProperty(STORAGE_ROOT);
        assertThat(generatedRoot).isNotBlank();
        assertThat(Paths.get(generatedRoot)).isAbsolute().isDirectory();

        assertRefreshes(Map.of());
    }

    @Test
    void isolatedH2Datasource_refreshesSuccessfully() {
        assertRefreshes(Map.of(
                DATASOURCE_URL, "jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1",
                DRIVER_CLASS, "org.h2.Driver"));
    }

    @Test
    void externalDatasourceAddedLater_failsBeforeBeanCreation() {
        Throwable cause = refreshFailure(Map.of(DATASOURCE_URL, "jdbc:postgresql://prod-db:5432/app"));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Refusing to start a test context against a non-test database")
                .hasMessageContaining("jdbc:postgresql://prod-db:5432/app");
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void incompatibleDriverForTestcontainers_failsBeforeBeanCreation() {
        Throwable cause = refreshFailure(Map.of(
                DATASOURCE_URL, "jdbc:tc:postgresql:17-alpine:///testdb",
                DRIVER_CLASS, "org.postgresql.Driver"));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(DRIVER_CLASS)
                .hasMessageContaining("org.postgresql.Driver");
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void incompatibleDriverForH2_failsBeforeBeanCreation() {
        Throwable cause = refreshFailure(Map.of(
                DATASOURCE_URL, "jdbc:h2:mem:testdb",
                DRIVER_CLASS, "org.postgresql.Driver"));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(DRIVER_CLASS)
                .hasMessageContaining("org.postgresql.Driver");
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void eurekaEnabledWithoutOptIn_failsBeforeBeanCreation() {
        Throwable cause = refreshFailure(Map.of(EUREKA_ENABLED, "true"));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EUREKA_ENABLED)
                .hasMessageContaining(EUREKA_OPT_IN);
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void eurekaZoneChangedWithoutOptIn_failsBeforeBeanCreation() {
        Throwable cause = refreshFailure(Map.of(EUREKA_ZONE, "http://127.0.0.1:8761/eureka/"));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EUREKA_ZONE)
                .hasMessageContaining(EUREKA_OPT_IN);
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void eurekaZoneWithOptIn_passesForLoopback() {
        assertRefreshes(Map.of(
                EUREKA_OPT_IN, "true",
                EUREKA_ENABLED, "true",
                EUREKA_ZONE, "http://127.0.0.1:12345/eureka/"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:x@example.com/eureka/",
            "http://discovery-server:8761/eureka/",
            "http://localhost:8761/eureka/",
            "http://127.0.0.1/eureka/",
            "http://127.0.0.1:12345/eureka/#fragment"
    })
    void craftedEurekaZoneWithOptIn_failsBeforeBeanCreation(String badZone) {
        Throwable cause = refreshFailure(Map.of(
                EUREKA_OPT_IN, "true",
                EUREKA_ZONE, badZone));

        assertThat(cause).isInstanceOf(IllegalStateException.class).hasMessageContaining(EUREKA_ZONE);
        assertThat(PROBE_CREATED).isFalse();
    }

    // =========================================================================
    // Part 3: Filesystem Storage Isolation Checks
    //
    // Containment is decided on real (resolved) paths only. Link tests create a
    // symbolic link, or on Windows fall back to a directory junction (which needs no
    // privilege); each skips itself only if neither can be created on this machine.
    // =========================================================================

    private static Path realTemp() {
        return TestIsolationGuard.realTempDirectory();
    }

    /** An absolute path that is outside temp wherever the checkout or working directory is. */
    private static Path outsideTempPath() {
        return realTemp().getRoot().resolve("talent-hiring-guard-outside-" + UUID.randomUUID());
    }

    /** A fresh directory outside temp; tests that need one skip if none can be created. */
    private static Path createOutsideDirectory() {
        Path base = Paths.get("target").toAbsolutePath().normalize();
        try {
            Path real = Files.createDirectories(base).toRealPath();
            Assumptions.assumeFalse(real.startsWith(realTemp()),
                    "the build directory is inside temp, so it cannot serve as an outside target");
            return Files.createDirectory(real.resolve("guard-link-target-" + UUID.randomUUID()));
        } catch (IOException e) {
            Assumptions.abort("cannot create a directory outside temp: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /**
     * Creates {@code link} pointing at the directory {@code target}: a symbolic link if the
     * OS allows it, else on Windows a directory junction. Skips the calling test (only)
     * when neither is possible.
     */
    private static Path createDirectoryLink(Path link, Path target) {
        try {
            return Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException | SecurityException symlinkFailure) {
            if (isWindows() && createJunction(link, target)) {
                return link;
            }
            Assumptions.abort("cannot create a directory link on this machine: "
                    + symlinkFailure.getClass().getSimpleName());
            return null;
        }
    }

    private static boolean createJunction(Path link, Path target) {
        try {
            Process process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectErrorStream(true)
                    .start();
            process.getInputStream().readAllBytes();
            return process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0
                    && Files.exists(link, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Deletes a link (never what it points to), then any listed directories, ignoring leftovers. */
    private static void cleanUp(Path link, Path... directories) {
        try {
            if (link != null) {
                Files.deleteIfExists(link);
            }
            for (Path directory : directories) {
                if (directory != null) {
                    Files.deleteIfExists(directory);
                }
            }
        } catch (IOException ignored) {
            // A leftover empty test directory is harmless.
        }
    }

    private static Path uniqueTempName(String prefix) {
        return realTemp().resolve(prefix + UUID.randomUUID());
    }

    private static void assertStorageRejected(String storageRoot, String expectedReason) {
        Throwable cause = refreshFailure(Map.of(STORAGE_ROOT, storageRoot));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(STORAGE_ROOT)
                .hasMessageContaining(expectedReason);
        if (Paths.get(storageRoot).isAbsolute()) {
            // The message never shows a real path (short relative values may collide with the property name).
            assertThat(cause).hasMessageNotContaining(storageRoot);
        }
        assertThat(PROBE_CREATED).as("no bean may be created for a rejected storage root").isFalse();
    }

    // ---- accepted

    @Test
    void storageRoot_validUniqueChildDirectoryUnderTemp_isAccepted() throws IOException {
        Path child = Files.createTempDirectory("document-service-test-child-");
        try {
            assertRefreshes(Map.of(STORAGE_ROOT, child.toString()));
        } finally {
            Files.deleteIfExists(child);
        }
    }

    @Test
    void storageRoot_notYetCreatedChildUnderTemp_isAccepted() {
        assertRefreshes(Map.of(STORAGE_ROOT, uniqueTempName("document-service-not-yet-created-").toString()));
    }

    // ---- missing, blank, relative, outside, temp itself, traversal

    @Test
    void storageRoot_missingProperty_isRejectedByTheGuardDirectly() {
        StandardEnvironment environment = isolatedEnvironment(Map.of());
        PropertySource<?> isolation = environment.getPropertySources().get("testDatabaseIsolation");
        assertThat(isolation).isInstanceOf(MapPropertySource.class);
        ((MapPropertySource) isolation).getSource().remove(STORAGE_ROOT);
        assertThat(environment.getProperty(STORAGE_ROOT)).as("property must be absent").isNull();

        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(environment))
                .withMessageContaining(STORAGE_ROOT)
                .withMessageContaining("missing or blank");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "\t"})
    void storageRoot_blankOrWhitespace_failsBeforeBeanCreation(String blankRoot) {
        Throwable cause = refreshFailure(Map.of(STORAGE_ROOT, blankRoot));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(STORAGE_ROOT)
                .hasMessageContaining("missing or blank");
        assertThat(PROBE_CREATED).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"./storage", "storage", "../storage", "storage/../other"})
    void storageRoot_relativePath_isRejectedWhateverTheWorkingDirectory(String relative) {
        assertStorageRejected(relative, "must be an absolute path");
    }

    @Test
    void storageRoot_absolutePathOutsideTemp_failsBeforeBeanCreation() {
        assertStorageRejected(outsideTempPath().toString(), NOT_INSIDE_TEMP);
    }

    @Test
    void storageRoot_equalToTempDirectoryItself_failsBeforeBeanCreation() {
        assertStorageRejected(realTemp().toString(), NOT_INSIDE_TEMP);
    }

    @Test
    void storageRoot_escapingTempDirectoryWithDotDot_failsBeforeBeanCreation() {
        assertStorageRejected(realTemp().resolve("child/../../escaped-storage").toString(), NOT_INSIDE_TEMP);
    }

    // ---- links (symlink or junction)

    @Test
    void storageRoot_linkInsideTempPointingOutside_isRejected() {
        Path outside = createOutsideDirectory();
        Path link = uniqueTempName("document-service-escape-link-");
        try {
            createDirectoryLink(link, outside);

            assertStorageRejected(link.toString(), NOT_INSIDE_TEMP);
        } finally {
            cleanUp(link, outside);
        }
    }

    @Test
    void storageRoot_notYetCreatedChildBeneathAnEscapingLink_isRejected() {
        Path outside = createOutsideDirectory();
        Path link = uniqueTempName("document-service-escape-link-");
        try {
            createDirectoryLink(link, outside);
            Path child = link.resolve("new-root-" + UUID.randomUUID());
            assertThat(Files.exists(child, LinkOption.NOFOLLOW_LINKS)).isFalse();

            assertStorageRejected(child.toString(), NOT_INSIDE_TEMP);
            assertThat(Files.exists(child, LinkOption.NOFOLLOW_LINKS)).as("nothing was created").isFalse();
        } finally {
            cleanUp(link, outside);
        }
    }

    @Test
    void storageRoot_danglingLinkInsideTemp_isRejected() throws IOException {
        Path vanished = Files.createTempDirectory("document-service-vanishing-target-");
        Path link = uniqueTempName("document-service-dangling-link-");
        try {
            createDirectoryLink(link, vanished);
            Files.delete(vanished);

            assertStorageRejected(link.toString(), "could not be resolved");
            assertStorageRejected(link.resolve("child").toString(), "could not be resolved");
        } finally {
            cleanUp(link, vanished);
        }
    }

    @Test
    void storageRoot_aliasOfTheTempDirectory_isJudgedByWhatItResolvesTo() {
        Path alias = uniqueTempName("document-service-temp-alias-");
        try {
            createDirectoryLink(alias, realTemp());

            // A child spelled through the alias really lives in temp: accepted.
            assertRefreshes(Map.of(STORAGE_ROOT, alias.resolve("child-" + UUID.randomUUID()).toString()));
            // The alias itself is just another spelling of temp: rejected.
            PROBE_CREATED.set(false);
            assertStorageRejected(alias.toString(), NOT_INSIDE_TEMP);
        } finally {
            cleanUp(alias);
        }
    }

    // =========================================================================
    // Database isolation, checked with Spring Boot's Binder: the datasource URL and
    // driver, Hikari's jdbc-url, Flyway's own URL, JNDI and Hikari's alternate
    // connection settings, in every spelling and from every source Spring Boot binds.
    // =========================================================================

    private static final String DB_EXTERNAL = "jdbc:postgresql://prod-db.internal:5432/app_db";
    private static final String DB_ISOLATED = "jdbc:tc:postgresql:17-alpine:///guard_db_test";
    private static final String DB_REFUSED = "Refusing to start a test context";

    // Fixtures for the real Spring test lifecycle: no @Test methods and not named *Test,
    // so no runner discovers them; TestContextManager boots them as the framework would.

    @SpringBootTest(classes = MinimalApplication.class)
    static class DbDynamicHikariFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add("spring.datasource.hikari.jdbcUrl", () -> DB_EXTERNAL);
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DbDynamicFlywayFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add("spring.flyway.url", () -> DB_EXTERNAL);
        }
    }

    @SpringBootTest(classes = MinimalApplication.class, properties = "spring.flyway.url=" + DB_EXTERNAL)
    static class DbPropertiesFlywayFixture {
    }

    private static void assertDbFixtureRejected(Class<?> fixture, String property) {
        Throwable cause = null;
        try {
            new TestContextManager(fixture).prepareTestInstance(fixture.getDeclaredConstructor().newInstance());
        } catch (Throwable t) {
            cause = NestedExceptionUtils.getMostSpecificCause(t);
        }
        assertThat(cause).as(fixture.getSimpleName()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(DB_REFUSED)
                .hasMessageContaining(property);
        assertThat(PROBE_CREATED).as("no bean may be created for " + fixture.getSimpleName()).isFalse();
    }

    /** {@code osEnvironment} replaces the real OS environment (lowest precedence); {@code later} goes on top. */
    private static StandardEnvironment dbEnvironment(Map<String, Object> osEnvironment, PropertySource<?> later) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new HashMap<>(osEnvironment)));
        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());
        if (later != null) {
            environment.getPropertySources().addFirst(later);
        }
        return environment;
    }

    private static PropertySource<?> dbLater(Map<String, Object> properties) {
        return new MapPropertySource("db-added-after-isolation", new HashMap<>(properties));
    }

    private static GenericApplicationContext dbContext(Map<String, Object> osEnvironment, PropertySource<?> later) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(dbEnvironment(osEnvironment, later));
        new TestIsolationGuard().initialize(context);
        context.registerBean(Probe.class);
        return context;
    }

    private static Throwable dbRefreshFailure(Map<String, Object> osEnvironment, PropertySource<?> later) {
        try (GenericApplicationContext context = dbContext(osEnvironment, later)) {
            Throwable failure = catchThrowable(context::refresh);
            assertThat(failure).as("refresh must fail").isNotNull();
            return NestedExceptionUtils.getMostSpecificCause(failure);
        }
    }

    private static void assertDbRejected(Map<String, Object> osEnvironment, PropertySource<?> later,
                                         String... messageParts) {
        Throwable cause = dbRefreshFailure(osEnvironment, later);
        assertThat(cause).isInstanceOf(IllegalStateException.class);
        for (String part : messageParts) {
            assertThat(cause).hasMessageContaining(part);
        }
        assertThat(PROBE_CREATED).as("no bean may be created for a rejected database setting").isFalse();
    }

    private static void assertDbRefreshes(Map<String, Object> osEnvironment, PropertySource<?> later) {
        try (GenericApplicationContext context = dbContext(osEnvironment, later)) {
            assertThatCode(context::refresh).doesNotThrowAnyException();
        }
        assertThat(PROBE_CREATED).isTrue();
    }

    @Test
    void database_dynamicHikariJdbcUrl_isRejectedBeforeBeanCreation() {
        assertDbFixtureRejected(DbDynamicHikariFixture.class, TestIsolationGuard.HIKARI_JDBC_URL);
    }

    @Test
    void database_dynamicFlywayUrl_isRejectedBeforeBeanCreation() {
        assertDbFixtureRejected(DbDynamicFlywayFixture.class, TestIsolationGuard.FLYWAY_URL);
    }

    @Test
    void database_springBootTestPropertiesFlywayUrl_isRejectedBeforeBeanCreation() {
        assertDbFixtureRejected(DbPropertiesFlywayFixture.class, TestIsolationGuard.FLYWAY_URL);
    }

    @Test
    void database_isolatedHikariAndFlywayUrls_refresh() {
        assertDbRefreshes(Map.of(), dbLater(Map.of(
                TestIsolationGuard.HIKARI_JDBC_URL, DB_ISOLATED, TestIsolationGuard.FLYWAY_URL, DB_ISOLATED)));
    }

    @Test
    void database_osEnvironmentDatasourceUrl_isOverriddenByTheIsolationDefaults() {
        // A real SPRING_DATASOURCE_URL ranks below TestDatabaseIsolation, so it never wins.
        assertDbRefreshes(Map.of("SPRING_DATASOURCE_URL", DB_EXTERNAL), null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:h2:file:./guard", "jdbc:h2:tcp://db/guard", "JDBC:TC:postgresql:17:///guard"})
    void database_nonIsolatedDatasourceUrl_isRejected(String url) {
        assertDbRejected(Map.of(), dbLater(Map.of(TestIsolationGuard.DATASOURCE_URL, url)),
                DB_REFUSED, TestIsolationGuard.DATASOURCE_URL);
    }

    @Test
    void database_driverInRelaxedSpelling_isChecked() {
        assertDbRejected(Map.of(), dbLater(Map.of("spring.datasource.driverClassName", "org.postgresql.Driver")),
                TestIsolationGuard.DATASOURCE_DRIVER, "org.postgresql.Driver");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "spring.datasource.hikari.jdbc-url",
            "spring.datasource.hikari.jdbcUrl",
            "spring.datasource.hikari.jdbcurl",
            "spring.datasource.hikari.jdbc_url"
    })
    void database_externalHikariJdbcUrl_inAnyRelaxedSpelling_isRejected(String spelling) {
        assertDbRejected(Map.of(), dbLater(Map.of(spelling, DB_EXTERNAL)), DB_REFUSED, TestIsolationGuard.HIKARI_JDBC_URL);
    }

    @Test
    void database_externalHikariJdbcUrl_asRealEnvironmentVariable_isRejected() {
        // TestDatabaseIsolation does not touch Hikari, so a real environment variable would reach the pool.
        assertDbRejected(Map.of("SPRING_DATASOURCE_HIKARI_JDBCURL", DB_EXTERNAL), null,
                DB_REFUSED, TestIsolationGuard.HIKARI_JDBC_URL);
    }

    @Test
    void database_hikariEnvironmentVariableName_isJudgedExactlyAsSpringBootBindsIt() {
        // Spring Boot maps SPRING_DATASOURCE_HIKARI_JDBCURL only in the real OS environment source
        // ("systemEnvironment"); the guard binds with the same Binder, so it judges exactly what the
        // connection pool would receive.
        Map<String, Object> variable = Map.of("SPRING_DATASOURCE_HIKARI_JDBCURL", DB_EXTERNAL);

        StandardEnvironment otherSource = dbEnvironment(Map.of(),
                new SystemEnvironmentPropertySource("db-env-added-after-isolation", new HashMap<>(variable)));
        assertThat(Binder.get(otherSource).bind(TestIsolationGuard.HIKARI_JDBC_URL, String.class).isBound())
                .as("Spring Boot does not bind it from another source").isFalse();
        assertThatCode(() -> TestIsolationGuard.check(otherSource)).doesNotThrowAnyException();

        StandardEnvironment osEnvironment = dbEnvironment(variable, null);
        assertThat(Binder.get(osEnvironment).bind(TestIsolationGuard.HIKARI_JDBC_URL, String.class).orElse(null))
                .as("Spring Boot binds it from the OS environment").isEqualTo(DB_EXTERNAL);
        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(osEnvironment))
                .withMessageContaining(TestIsolationGuard.HIKARI_JDBC_URL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.flyway.url", "spring.flyway.URL"})
    void database_externalFlywayUrl_inRelaxedSpellings_isRejected(String spelling) {
        assertDbRejected(Map.of(), dbLater(Map.of(spelling, DB_EXTERNAL)), DB_REFUSED, TestIsolationGuard.FLYWAY_URL);
    }

    @Test
    void database_externalFlywayUrl_asRealEnvironmentVariable_isRejected() {
        assertDbRejected(Map.of("SPRING_FLYWAY_URL", DB_EXTERNAL), null, DB_REFUSED, TestIsolationGuard.FLYWAY_URL);
    }

    @Test
    void database_externalFlywayUrl_asHighPrecedenceEnvironmentVariable_isRejected() {
        assertDbRejected(Map.of(),
                new SystemEnvironmentPropertySource("db-env-added-after-isolation",
                        new HashMap<>(Map.of("SPRING_FLYWAY_URL", DB_EXTERNAL))),
                DB_REFUSED, TestIsolationGuard.FLYWAY_URL);
    }

    @Test
    void database_jndiDataSource_isRejected() {
        assertDbRejected(Map.of(), dbLater(Map.of("spring.datasource.jndi-name", "java:comp/env/jdbc/app")),
                TestIsolationGuard.DATASOURCE_JNDI_NAME);
    }

    @Test
    void database_hikariDataSourceClassName_isRejected() {
        assertDbRejected(Map.of(),
                dbLater(Map.of("spring.datasource.hikari.dataSourceClassName", "org.postgresql.ds.PGSimpleDataSource")),
                TestIsolationGuard.HIKARI_DATA_SOURCE_CLASS_NAME);
    }

    @Test
    void database_hikariDataSourceProperties_areRejected() {
        assertDbRejected(Map.of(), dbLater(Map.of("spring.datasource.hikari.data-source-properties.url", DB_EXTERNAL)),
                TestIsolationGuard.HIKARI_DATA_SOURCE_PROPERTIES);
    }

    @ParameterizedTest
    @ValueSource(strings = {TestIsolationGuard.DATASOURCE_URL, TestIsolationGuard.FLYWAY_URL, TestIsolationGuard.HIKARI_JDBC_URL})
    void database_rejectionMessages_neverShowCredentials(String property) {
        Throwable cause = dbRefreshFailure(Map.of(), dbLater(Map.of(property,
                "jdbc:postgresql://admin:s3cret-pw@prod-db:5432/app;password=s3cret-pw?password=s3cret-pw")));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(DB_REFUSED)
                .hasMessageContaining(property)
                .hasMessageNotContaining("s3cret-pw")
                .hasMessageNotContaining("admin");
        assertThat(PROBE_CREATED).isFalse();
    }
}
