package com.handigital.talenthiring.discoveryserver;

import org.springframework.test.context.DynamicPropertyRegistry;

import java.util.UUID;

/**
 * Test-only accounts. The passwords are random per test run, so no password is
 * written in the repository and none can match a real deployment.
 */
final class TestCredentials {

    static final String CLIENT_USERNAME = "test-registry-client";
    static final String CLIENT_PASSWORD = "client-" + UUID.randomUUID();
    static final String DASHBOARD_USERNAME = "test-dashboard-user";
    static final String DASHBOARD_PASSWORD = "dashboard-" + UUID.randomUUID();
    static final String READER_USERNAME = "test-registry-reader";
    static final String READER_PASSWORD = "reader-" + UUID.randomUUID();

    private TestCredentials() {
    }

    /** Higher precedence than the environment, so DISCOVERY_SERVER_* in the shell cannot interfere. */
    static void register(DynamicPropertyRegistry registry) {
        registry.add("discovery-server.security.client.username", () -> CLIENT_USERNAME);
        registry.add("discovery-server.security.client.password", () -> CLIENT_PASSWORD);
        registry.add("discovery-server.security.dashboard.username", () -> DASHBOARD_USERNAME);
        registry.add("discovery-server.security.dashboard.password", () -> DASHBOARD_PASSWORD);
        registry.add("discovery-server.security.registry-reader.username", () -> READER_USERNAME);
        registry.add("discovery-server.security.registry-reader.password", () -> READER_PASSWORD);
    }
}
