package com.handigital.talenthiring.apigateway.config;

import com.handigital.talenthiring.apigateway.discovery.DiscoveryRoutingProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiscoveryModeGuardTest {

    private static MockEnvironment supported() {
        return new MockEnvironment()
                .withProperty("eureka.client.enabled", "false")
                .withProperty("eureka.client.register-with-eureka", "false")
                .withProperty("gateway.discovery.enabled", "false");
    }

    private static void assertRejected(MockEnvironment environment, String property) {
        assertThatThrownBy(() -> DiscoveryModeGuard.check(environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(property)
                .hasMessageContaining("Values are not shown");
    }

    @Test
    void theShippedModeIsAccepted() {
        assertThatCode(() -> DiscoveryModeGuard.check(supported())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "False"})
    void eurekaClientOff_isAccepted(String value) {
        assertThatCode(() -> DiscoveryModeGuard.check(supported().withProperty("eureka.client.enabled", value)))
                .doesNotThrowAnyException();
    }

    @Test
    void missingDiscoveryFlag_meansOff() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("eureka.client.enabled", "false")
                .withProperty("eureka.client.register-with-eureka", "false");

        assertThatCode(() -> DiscoveryModeGuard.check(environment)).doesNotThrowAnyException();
    }

    // ---- registration: never

    @ParameterizedTest
    @ValueSource(strings = {"true", "yes", "on", "1"})
    void registration_isRejected(String value) {
        assertRejected(supported().withProperty("eureka.client.register-with-eureka", value),
                "eureka.client.register-with-eureka");
    }

    @Test
    void missingRegistrationFlag_isRejected_becauseSpringCloudDefaultsToRegistering() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("eureka.client.enabled", "false")
                .withProperty("gateway.discovery.enabled", "false");

        assertRejected(environment, "eureka.client.register-with-eureka");
    }

    @ParameterizedTest
    @ValueSource(strings = {"eureka.client.registerWithEureka", "eureka.client.register_with_eureka"})
    void registrationFlagInARelaxedSpelling_isRead(String property) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("eureka.client.enabled", "false")
                .withProperty(property, "true");

        assertRejected(environment, "eureka.client.register-with-eureka");
    }

    // ---- the Eureka client: exactly true or false; true needs the reader account

    private static final String READER_PASSWORD = "pw-do-not-echo-reader";

    private static MockEnvironment clientOn() {
        return supported()
                .withProperty("eureka.client.enabled", "true")
                .withProperty("eureka.client.service-url.defaultZone", "http://discovery-server:8761/eureka/")
                .withProperty("eureka-registry.username", "registry-reader")
                .withProperty("eureka-registry.password", READER_PASSWORD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "True"})
    void clientOnWithTheReaderAccount_isAccepted(String value) {
        assertThatCode(() -> DiscoveryModeGuard.check(clientOn().withProperty("eureka.client.enabled", value)))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "on", "1", "off", "no", "0", "", " false", "true ", "maybe"})
    void anyEurekaClientValueButTrueOrFalse_isRejected(String value) {
        // Spring Cloud starts the client for every value except "false"; the authenticated
        // registry client applies only to "true", so on/yes/1 would start without credentials.
        assertRejected(clientOn().withProperty("eureka.client.enabled", value), "eureka.client.enabled");
    }

    @Test
    void missingEurekaClientFlag_isRejected_becauseTheClientStartsWhenItIsMissing() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("eureka.client.register-with-eureka", "false");

        assertRejected(environment, "eureka.client.enabled");
    }

    @Test
    void clientOnWithoutCredentials_namesBothVariables() {
        MockEnvironment environment = supported()
                .withProperty("eureka.client.enabled", "true")
                .withProperty("eureka.client.service-url.defaultZone", "http://discovery-server:8761/eureka/");

        assertThatThrownBy(() -> DiscoveryModeGuard.check(environment))
                .hasMessageContaining("EUREKA_REGISTRY_USERNAME must be set")
                .hasMessageContaining("EUREKA_REGISTRY_PASSWORD must be set");
    }

    @Test
    void clientOnWithBlankOrMalformedCredentials_isRejectedWithoutEchoingThem() {
        assertThatThrownBy(() -> DiscoveryModeGuard.check(clientOn().withProperty("eureka-registry.password", " ")))
                .hasMessageContaining("EUREKA_REGISTRY_PASSWORD must be set");
        assertThatThrownBy(() -> DiscoveryModeGuard.check(clientOn().withProperty("eureka-registry.username", "")))
                .hasMessageContaining("EUREKA_REGISTRY_USERNAME must be set")
                .hasMessageNotContaining(READER_PASSWORD);
        assertThatThrownBy(() -> DiscoveryModeGuard.check(
                clientOn().withProperty("eureka-registry.username", "reader:" + READER_PASSWORD)))
                .hasMessageContaining("EUREKA_REGISTRY_USERNAME must not contain ':'")
                .hasMessageNotContaining(READER_PASSWORD);
    }

    @Test
    void credentialsFromEnvironmentVariables_areRead() {
        MockEnvironment environment = supported()
                .withProperty("eureka.client.enabled", "true")
                .withProperty("eureka.client.service-url.defaultZone", "http://discovery-server:8761/eureka/");
        environment.getPropertySources().addLast(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                Map.of("EUREKA_REGISTRY_USERNAME", "registry-reader", "EUREKA_REGISTRY_PASSWORD", READER_PASSWORD)));

        assertThatCode(() -> DiscoveryModeGuard.check(environment)).doesNotThrowAnyException();
    }

    @Test
    void credentialsAreNotRequiredWhileTheClientIsOff() {
        assertThatCode(() -> DiscoveryModeGuard.check(supported())).doesNotThrowAnyException();
    }

    // ---- registry URLs: http(s), a host, never user info

    @ParameterizedTest
    @ValueSource(strings = {
            "http://discovery-server:8761/eureka/",
            "https://registry.internal/eureka/",
            "http://discovery-server:8761/eureka/, http://discovery-server-2:8761/eureka/"
    })
    void credentialFreeHttpRegistryUrls_areAccepted(String urls) {
        assertThatCode(() -> DiscoveryModeGuard.check(
                clientOn().withProperty("eureka.client.service-url.defaultZone", urls))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://registry-reader:pw-do-not-echo-zone@discovery-server:8761/eureka/",
            "http://pw-do-not-echo-zone@discovery-server:8761/eureka/",
            "http://discovery-server:8761/eureka/,http://u:pw-do-not-echo-zone@other:8761/eureka/",
            "http://u:pw-do-not-echo-zone@/eureka/"
    })
    void registryUrlWithUserInfo_isRejectedWithoutEchoingIt(String urls) {
        assertThatThrownBy(() -> DiscoveryModeGuard.check(
                clientOn().withProperty("eureka.client.service-url.defaultZone", urls)))
                .hasMessageContaining("eureka.client.service-url.defaultZone")
                .hasMessageContaining("must not carry credentials")
                .hasMessageNotContaining("pw-do-not-echo-zone")
                .hasMessageNotContaining("discovery-server");
    }

    @Test
    void userInfoInAnotherZone_isRejected() {
        assertThatThrownBy(() -> DiscoveryModeGuard.check(clientOn()
                .withProperty("eureka.client.service-url.zone-b", "http://u:pw-do-not-echo-zone@other:8761/eureka/")))
                .hasMessageContaining("eureka.client.service-url.zone-b")
                .hasMessageNotContaining("pw-do-not-echo-zone");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://discovery-server/eureka/", "discovery-server:8761/eureka/", "/eureka/",
            "http://disc overy/eureka/", "http:///eureka/", ""})
    void malformedOrNonHttpRegistryUrl_isRejected(String url) {
        assertRejected(clientOn().withProperty("eureka.client.service-url.defaultZone", url),
                "eureka.client.service-url.defaultZone");
    }

    // ---- discovery routing: needs the Eureka client and a complete, valid allowlist

    private static MockEnvironment discoveryOn() {
        MockEnvironment environment = clientOn().withProperty("gateway.discovery.enabled", "true");
        for (String route : DiscoveryRoutingProperties.JAVA_ROUTES) {
            environment.withProperty("gateway.discovery.routes." + route + ".service-id", route + "-service")
                    .withProperty("gateway.discovery.routes." + route + ".instances", route + "-service:8080");
        }
        return environment;
    }

    @Test
    void discoveryRoutingWithTheClientAndAValidAllowlist_isAccepted() {
        assertThatCode(() -> DiscoveryModeGuard.check(discoveryOn())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "yes", "on"})
    void discoveryRoutingWithoutTheEurekaClient_isRejected(String value) {
        assertThatThrownBy(() -> DiscoveryModeGuard.check(supported().withProperty("gateway.discovery.enabled", value)))
                .hasMessageContaining("gateway.discovery.enabled=true needs eureka.client.enabled=true");
    }

    @Test
    void discoveryRoutingWithoutAnAllowlist_isRejectedNamingEveryRoute() {
        MockEnvironment environment = clientOn().withProperty("gateway.discovery.enabled", "true");

        assertThatThrownBy(() -> DiscoveryModeGuard.check(environment))
                .hasMessageContaining("gateway.discovery.routes.auth is missing")
                .hasMessageContaining("gateway.discovery.routes.offer is missing");
    }

    @Test
    void discoveryRoutingWithAMalformedOrForeignEntry_isRejectedWithoutEchoingIt() {
        assertThatThrownBy(() -> DiscoveryModeGuard.check(discoveryOn()
                .withProperty("gateway.discovery.routes.job.instances", "job-service:8082,http://evil-do-not-echo:1")))
                .hasMessageContaining("gateway.discovery.routes.job.instances[1]")
                .hasMessageNotContaining("evil-do-not-echo");
        assertThatThrownBy(() -> DiscoveryModeGuard.check(discoveryOn()
                .withProperty("gateway.discovery.routes.legacy.service-id", "legacy-api")
                .withProperty("gateway.discovery.routes.legacy.instances", "legacy-api:8000")))
                .hasMessageContaining("gateway.discovery.routes.legacy is not a discoverable route");
    }

    @Test
    void theAllowlistIsNotRequiredWhileDiscoveryIsOff() {
        assertThatCode(() -> DiscoveryModeGuard.check(clientOn())).doesNotThrowAnyException();
    }

    @Test
    void malformedDiscoveryFlag_isRejected() {
        assertRejected(supported().withProperty("gateway.discovery.enabled", "maybe"), "gateway.discovery.enabled");
    }

    @Test
    void registryCredentialsToStringRedactsThePassword() {
        assertThat(new EurekaRegistryClientConfig.RegistryCredentials("registry-reader", READER_PASSWORD).toString())
                .contains("registry-reader", "<redacted>")
                .doesNotContain(READER_PASSWORD);
    }

    @Test
    void rejectionsNeverShowTheValue() {
        MockEnvironment environment = supported()
                .withProperty("eureka.client.enabled", "do-not-echo-1")
                .withProperty("eureka.client.register-with-eureka", "do-not-echo-2")
                .withProperty("gateway.discovery.enabled", "do-not-echo-3");

        assertThatThrownBy(() -> DiscoveryModeGuard.check(environment))
                .hasMessageNotContaining("do-not-echo");
    }
}
