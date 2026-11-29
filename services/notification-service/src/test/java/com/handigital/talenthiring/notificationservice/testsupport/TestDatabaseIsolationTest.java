package com.handigital.talenthiring.notificationservice.testsupport;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves the safety net itself: even when the developer database (or an env
 * var such as NOTIFICATION_DB_URL) is configured, a test context is redirected
 * to the Testcontainers URL.
 */
class TestDatabaseIsolationTest {

    private static final String DEVELOPER_DB_URL =
            "jdbc:postgresql://localhost:5432/notification_db?options=-c%20TimeZone=Asia%2FKolkata";

    @Test
    void developerDatabaseUrl_isReplacedByTestcontainers() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MockPropertySource()
                .withProperty("spring.datasource.url", DEVELOPER_DB_URL));

        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());

        assertEquals(TestDatabaseIsolation.TEST_DATASOURCE_URL, environment.getProperty("spring.datasource.url"));
        assertEquals("org.testcontainers.jdbc.ContainerDatabaseDriver",
                environment.getProperty("spring.datasource.driver-class-name"));
    }

    @Test
    void onlyThrowawayDatabasesCountAsIsolated() {
        assertTrue(TestDatabaseIsolation.isIsolated("jdbc:tc:postgresql:17-alpine:///notification_test_db"));
        assertFalse(TestDatabaseIsolation.isIsolated(DEVELOPER_DB_URL));
        assertFalse(TestDatabaseIsolation.isIsolated(null));
    }
}
