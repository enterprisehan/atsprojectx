package com.handigital.talenthiring.discoveryserver.config;

import com.handigital.talenthiring.discoveryserver.config.DiscoverySecurityProperties.Account;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class DiscoverySecurityPropertiesTest {

    private static final String CLIENT_PASSWORD = "c".repeat(20);
    private static final String DASHBOARD_PASSWORD = "d".repeat(20);

    @Test
    void validAccountsPass() {
        assertThatCode(() -> properties(new Account("client", CLIENT_PASSWORD), new Account("admin", DASHBOARD_PASSWORD))
                .validate()).doesNotThrowAnyException();
    }

    @Test
    void missingAccountsNameEveryVariable() {
        assertThatIllegalStateException()
                .isThrownBy(() -> properties(null, new Account("", " ")).validate())
                .withMessageContaining("there are no defaults")
                .withMessageContaining("DISCOVERY_SERVER_CLIENT_USERNAME must be set")
                .withMessageContaining("DISCOVERY_SERVER_CLIENT_PASSWORD must be set")
                .withMessageContaining("DISCOVERY_SERVER_DASHBOARD_USERNAME must be set")
                .withMessageContaining("DISCOVERY_SERVER_DASHBOARD_PASSWORD must be set");
    }

    @Test
    void shortPasswordIsRejectedWithoutEchoingIt() {
        String shortPassword = "s".repeat(15);

        assertThatIllegalStateException()
                .isThrownBy(() -> properties(new Account("client", shortPassword), new Account("admin", DASHBOARD_PASSWORD))
                        .validate())
                .withMessageContaining("DISCOVERY_SERVER_CLIENT_PASSWORD must be at least 16 characters")
                .withMessageNotContaining(shortPassword);
    }

    @Test
    void passwordLongerThanBcryptLimitIsRejected() {
        String longPassword = "x".repeat(73);

        assertThatIllegalStateException()
                .isThrownBy(() -> properties(new Account("client", CLIENT_PASSWORD), new Account("admin", longPassword))
                        .validate())
                .withMessageContaining("DISCOVERY_SERVER_DASHBOARD_PASSWORD must be at most 72 bytes")
                .withMessageNotContaining(longPassword);
    }

    @Test
    void usernameWithColonIsRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> properties(new Account("cli:ent", CLIENT_PASSWORD), new Account("admin", DASHBOARD_PASSWORD))
                        .validate())
                .withMessageContaining("DISCOVERY_SERVER_CLIENT_USERNAME must not contain ':'");
    }

    @Test
    void accountsMustBeDistinct() {
        assertThatIllegalStateException()
                .isThrownBy(() -> properties(new Account("same", CLIENT_PASSWORD), new Account("same", DASHBOARD_PASSWORD))
                        .validate())
                .withMessageContaining("USERNAME must differ");
        assertThatIllegalStateException()
                .isThrownBy(() -> properties(new Account("client", CLIENT_PASSWORD), new Account("admin", CLIENT_PASSWORD))
                        .validate())
                .withMessageContaining("PASSWORD must differ")
                .withMessageNotContaining(CLIENT_PASSWORD);
    }

    @Test
    void usernamesDifferingOnlyInCaseAreRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> properties(new Account("Admin", CLIENT_PASSWORD), new Account("admin", DASHBOARD_PASSWORD))
                        .validate())
                .withMessageContaining("USERNAME must differ (usernames are case-insensitive)")
                .withMessageNotContaining(CLIENT_PASSWORD)
                .withMessageNotContaining(DASHBOARD_PASSWORD);
    }

    @Test
    void toStringRedactsPasswords() {
        DiscoverySecurityProperties properties =
                properties(new Account("client", CLIENT_PASSWORD), new Account("admin", DASHBOARD_PASSWORD));

        assertThat(properties.toString())
                .contains("client", "admin", "<redacted>")
                .doesNotContain(CLIENT_PASSWORD, DASHBOARD_PASSWORD);
    }

    private static DiscoverySecurityProperties properties(Account client, Account dashboard) {
        return new DiscoverySecurityProperties(client, dashboard, null);
    }

    // ---- the optional read-only account

    private static final String READER_PASSWORD = "r".repeat(20);

    private static DiscoverySecurityProperties withReader(Account reader) {
        return new DiscoverySecurityProperties(new Account("client", CLIENT_PASSWORD),
                new Account("admin", DASHBOARD_PASSWORD), reader);
    }

    @Test
    void readerIsOptional_unsetMeansNoAccount() {
        for (Account unset : new Account[] {null, new Account(null, null), new Account("", ""), new Account(" ", "")}) {
            DiscoverySecurityProperties properties = withReader(unset);

            assertThatCode(properties::validate).doesNotThrowAnyException();
            assertThat(properties.registryReaderConfigured()).isFalse();
        }
    }

    @Test
    void configuredReaderPasses() {
        DiscoverySecurityProperties properties = withReader(new Account("gateway-reader", READER_PASSWORD));

        assertThatCode(properties::validate).doesNotThrowAnyException();
        assertThat(properties.registryReaderConfigured()).isTrue();
    }

    @Test
    void halfConfiguredReaderIsRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account("gateway-reader", "")).validate())
                .withMessageContaining("DISCOVERY_SERVER_REGISTRY_READER_PASSWORD must be set");
        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account(null, READER_PASSWORD)).validate())
                .withMessageContaining("DISCOVERY_SERVER_REGISTRY_READER_USERNAME must be set")
                .withMessageNotContaining(READER_PASSWORD);
    }

    @Test
    void weakOrMalformedReaderIsRejectedWithoutEchoingIt() {
        String shortPassword = "s".repeat(15);

        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account("gateway-reader", shortPassword)).validate())
                .withMessageContaining("DISCOVERY_SERVER_REGISTRY_READER_PASSWORD must be at least 16 characters")
                .withMessageNotContaining(shortPassword);
        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account("gateway:reader", READER_PASSWORD)).validate())
                .withMessageContaining("DISCOVERY_SERVER_REGISTRY_READER_USERNAME must not contain ':'");
    }

    @Test
    void readerMustDifferFromBothOtherAccounts() {
        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account("CLIENT", READER_PASSWORD)).validate())
                .withMessageContaining("DISCOVERY_SERVER_CLIENT_USERNAME and DISCOVERY_SERVER_REGISTRY_READER_USERNAME "
                        + "must differ");
        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account("admin", READER_PASSWORD)).validate())
                .withMessageContaining("DISCOVERY_SERVER_DASHBOARD_USERNAME and DISCOVERY_SERVER_REGISTRY_READER_USERNAME "
                        + "must differ");
        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account("gateway-reader", CLIENT_PASSWORD)).validate())
                .withMessageContaining("DISCOVERY_SERVER_CLIENT_PASSWORD and DISCOVERY_SERVER_REGISTRY_READER_PASSWORD "
                        + "must differ")
                .withMessageNotContaining(CLIENT_PASSWORD);
        assertThatIllegalStateException()
                .isThrownBy(() -> withReader(new Account("gateway-reader", DASHBOARD_PASSWORD)).validate())
                .withMessageContaining("DISCOVERY_SERVER_DASHBOARD_PASSWORD and DISCOVERY_SERVER_REGISTRY_READER_PASSWORD "
                        + "must differ")
                .withMessageNotContaining(DASHBOARD_PASSWORD);
    }

    @Test
    void toStringRedactsTheReaderPassword() {
        assertThat(withReader(new Account("gateway-reader", READER_PASSWORD)).toString())
                .contains("gateway-reader", "<redacted>")
                .doesNotContain(READER_PASSWORD);
    }
}
