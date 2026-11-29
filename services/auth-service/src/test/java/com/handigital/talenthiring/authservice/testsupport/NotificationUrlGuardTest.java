package com.handigital.talenthiring.authservice.testsupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * NotificationUrlGuard against values that arrive after TestDatabaseIsolation has run,
 * the way {@code @DynamicPropertySource} values do (a property source added above
 * it). The check runs while the context refreshes, before any bean is created, so a
 * rejected URL never reaches a RestClient. {@link Probe} records whether any bean
 * was instantiated.
 */
class NotificationUrlGuardTest {

    private static final String NOTIFICATION_URL = TestDatabaseIsolation.NOTIFICATION_BASE_URL;
    private static final String OPT_IN = TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY;
    private static final AtomicBoolean PROBE_CREATED = new AtomicBoolean();

    static class Probe {
        Probe() {
            PROBE_CREATED.set(true);
        }
    }

    @BeforeEach
    void reset() {
        PROBE_CREATED.set(false);
    }

    /** A context whose environment went through TestDatabaseIsolation, then got {@code later} on top. */
    private static GenericApplicationContext context(Map<String, Object> later) {
        StandardEnvironment environment = new StandardEnvironment();
        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());
        if (!later.isEmpty()) {
            environment.getPropertySources().addFirst(new MapPropertySource("added-after-isolation", later));
        }
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(environment);
        new NotificationUrlGuard().initialize(context);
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
    void theDefaultDiscardPortPasses() {
        assertRefreshes(Map.of());
    }

    @Test
    void anExternalUrlAddedLaterWithoutTheOptIn_failsBeforeAnyBeanIsCreated() {
        Throwable cause = refreshFailure(Map.of(NOTIFICATION_URL, "http://notification.example.invalid:8089"));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(NOTIFICATION_URL)
                .hasMessageNotContaining("example.invalid");
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void evenALoopbackUrlAddedLaterNeedsTheOptIn() {
        Throwable cause = refreshFailure(Map.of(NOTIFICATION_URL, "http://127.0.0.1:12345"));

        assertThat(cause).isInstanceOf(IllegalStateException.class).hasMessageContaining(OPT_IN);
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void withTheOptIn_aLoopbackStubUrlAddedLaterPasses() {
        assertRefreshes(Map.of(OPT_IN, "true", NOTIFICATION_URL, "http://127.0.0.1:12345"));
    }

    // A real SpringApplication loads TestDatabaseIsolation and TestIsolationGuard from
    // META-INF/spring.factories, as every @SpringBootTest context does.

    @Configuration(proxyBeanMethods = false)
    static class MinimalApplication {
        @Bean
        Probe probe() {
            return new Probe();
        }
    }

    private static SpringApplication application(Map<String, Object> later) {
        SpringApplication application = new SpringApplication(MinimalApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setBannerMode(Banner.Mode.OFF);
        application.addInitializers(context -> context.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("added-after-isolation", later)));
        return application;
    }

    @Test
    void throughSpringFactories_aRealApplicationRejectsAnExternalUrlAddedLater() {
        Throwable failure = catchThrowable(() ->
                application(Map.of(NOTIFICATION_URL, "http://notification.example.invalid:8089")).run());

        assertThat(failure).isNotNull();
        assertThat(NestedExceptionUtils.getMostSpecificCause(failure)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(NOTIFICATION_URL)
                .hasMessageNotContaining("example.invalid");
        assertThat(PROBE_CREATED).isFalse();
    }

    @Test
    void throughSpringFactories_aRealApplicationAcceptsAnOptedInLoopbackUrl() {
        try (ConfigurableApplicationContext context =
                     application(Map.of(OPT_IN, "true", NOTIFICATION_URL, "http://127.0.0.1:12345")).run()) {
            assertThat(context.getEnvironment().getProperty(NOTIFICATION_URL)).isEqualTo("http://127.0.0.1:12345");
        }
        assertThat(PROBE_CREATED).isTrue();
    }

    @Test
    void withTheOptIn_aCraftedOrExternalUrlAddedLaterFailsBeforeAnyBeanIsCreated() {
        for (String url : new String[] {"http://127.0.0.1:x@example.com/", "http://notification-service:8089"}) {
            Throwable cause = refreshFailure(Map.of(OPT_IN, "true", NOTIFICATION_URL, url));

            assertThat(cause).as(url).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(NOTIFICATION_URL)
                    .hasMessageNotContaining(url);
            assertThat(PROBE_CREATED).as(url).isFalse();
        }
    }
}
