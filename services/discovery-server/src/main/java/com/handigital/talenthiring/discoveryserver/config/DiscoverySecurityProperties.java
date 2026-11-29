package com.handigital.talenthiring.discoveryserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The accounts of the registry: {@code client} for Eureka clients on
 * /eureka/**, {@code dashboard} for people on the dashboard, and the optional
 * {@code registry-reader}, which may only read the registry (the API Gateway).
 * None has a default; {@link #validate()} refuses to start without the first
 * two, and with a reader that is only half configured.
 *
 * <p>Validation runs after binding, not during it, so a failure report never
 * prints a property value. {@code toString()} never includes a password.
 */
@ConfigurationProperties("discovery-server.security")
public record DiscoverySecurityProperties(Account client, Account dashboard, Account registryReader) {

    static final int MIN_PASSWORD_LENGTH = 16;
    /** BCrypt uses only the first 72 bytes, and Spring Security rejects longer passwords. */
    static final int MAX_PASSWORD_BYTES = 72;

    static final String CLIENT_PREFIX = "DISCOVERY_SERVER_CLIENT";
    static final String DASHBOARD_PREFIX = "DISCOVERY_SERVER_DASHBOARD";
    static final String READER_PREFIX = "DISCOVERY_SERVER_REGISTRY_READER";

    public record Account(String username, String password) {

        boolean isEmpty() {
            return (username == null || username.isBlank()) && (password == null || password.isBlank());
        }

        @Override
        public String toString() {
            return "Account[username=" + username + ", password=<redacted>]";
        }
    }

    /**
     * True when the read-only account is set. Unset (both values empty), it does
     * not exist and nothing can authenticate as it.
     */
    public boolean registryReaderConfigured() {
        return registryReader != null && !registryReader.isEmpty();
    }

    /**
     * Fails with every problem found, naming the environment variable to fix.
     * Never echoes a value.
     */
    public void validate() {
        List<String> problems = new ArrayList<>();
        check(client, CLIENT_PREFIX, problems);
        check(dashboard, DASHBOARD_PREFIX, problems);
        if (registryReaderConfigured()) {
            check(registryReader, READER_PREFIX, problems);
        }
        if (problems.isEmpty()) {
            Map<String, Account> accounts = new LinkedHashMap<>();
            accounts.put(CLIENT_PREFIX, client);
            accounts.put(DASHBOARD_PREFIX, dashboard);
            if (registryReaderConfigured()) {
                accounts.put(READER_PREFIX, registryReader);
            }
            requireDistinct(accounts, problems);
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Discovery Server credentials are not configured correctly; "
                    + "there are no defaults. " + String.join("; ", problems) + ".");
        }
    }

    /**
     * Every pair of accounts must differ in username and in password. Usernames are
     * compared the way InMemoryUserDetailsManager stores them (lower case,
     * Locale.ROOT): "Admin" and "admin" are the same login there, so they must not
     * pass as two accounts here.
     */
    private static void requireDistinct(Map<String, Account> accounts, List<String> problems) {
        List<Map.Entry<String, Account>> entries = List.copyOf(accounts.entrySet());
        for (int i = 0; i < entries.size(); i++) {
            for (int j = i + 1; j < entries.size(); j++) {
                String first = entries.get(i).getKey();
                String second = entries.get(j).getKey();
                Account a = entries.get(i).getValue();
                Account b = entries.get(j).getValue();
                if (a.username().toLowerCase(Locale.ROOT).equals(b.username().toLowerCase(Locale.ROOT))) {
                    problems.add(first + "_USERNAME and " + second + "_USERNAME must differ "
                            + "(usernames are case-insensitive)");
                }
                if (a.password().equals(b.password())) {
                    problems.add(first + "_PASSWORD and " + second + "_PASSWORD must differ");
                }
            }
        }
    }

    private static void check(Account account, String prefix, List<String> problems) {
        String username = account == null ? null : account.username();
        String password = account == null ? null : account.password();
        if (username == null || username.isBlank()) {
            problems.add(prefix + "_USERNAME must be set");
        } else if (username.contains(":")) {
            problems.add(prefix + "_USERNAME must not contain ':'");
        }
        if (password == null || password.isBlank()) {
            problems.add(prefix + "_PASSWORD must be set");
        } else if (password.length() < MIN_PASSWORD_LENGTH) {
            problems.add(prefix + "_PASSWORD must be at least " + MIN_PASSWORD_LENGTH + " characters");
        } else if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            problems.add(prefix + "_PASSWORD must be at most " + MAX_PASSWORD_BYTES + " bytes (UTF-8)");
        }
    }
}
