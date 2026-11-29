package com.handigital.talenthiring.offerservice.testsupport;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves the safety net itself: even when the developer database (or an env
 * var such as OFFER_DB_URL) is configured, a test context is redirected to the
 * Testcontainers URL and every downstream service to the discard port.
 */
class TestDatabaseIsolationTest {

    private static final String DEVELOPER_DB_URL =
            "jdbc:postgresql://localhost:5432/offer_db?options=-c%20TimeZone=Asia%2FKolkata";

    @Test
    void developerDatabaseUrl_isReplacedByTestcontainers() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MockPropertySource()
                .withProperty("spring.datasource.url", DEVELOPER_DB_URL)
                .withProperty("application-service.base-url", "http://localhost:8084")
                .withProperty("candidate-service.base-url", "http://localhost:8083")
                .withProperty("job-service.base-url", "http://localhost:8082")
                .withProperty("notification-service.base-url", "http://localhost:8089"));

        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());

        assertEquals(TestDatabaseIsolation.TEST_DATASOURCE_URL, environment.getProperty("spring.datasource.url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("application-service.base-url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("candidate-service.base-url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("job-service.base-url"));
        assertEquals("http://127.0.0.1:9", environment.getProperty("notification-service.base-url"));
    }

    @Test
    void onlyThrowawayDatabasesCountAsIsolated() {
        assertTrue(TestDatabaseIsolation.isIsolated("jdbc:tc:postgresql:17-alpine:///offer_test_db"));
        assertFalse(TestDatabaseIsolation.isIsolated(DEVELOPER_DB_URL));
        assertFalse(TestDatabaseIsolation.isIsolated(null));
    }
}
