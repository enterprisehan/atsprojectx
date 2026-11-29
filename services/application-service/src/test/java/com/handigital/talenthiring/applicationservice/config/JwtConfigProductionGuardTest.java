package com.handigital.talenthiring.applicationservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bundled public key's private half is in the Git history, so under a
 * production profile this service must refuse it instead of silently trusting
 * tokens anyone can mint. Development and tests keep the fallback.
 */
class JwtConfigProductionGuardTest {

    private static final String SETTING = "AUTH_JWT_PUBLIC_KEY";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void productionProfileWithoutKeyFailsFast(String profile) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profile);

        assertThatThrownBy(() -> new JwtConfig("", environment).jwtPublicKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production mode requires " + SETTING)
                .hasMessageContaining("strictly prohibited in production");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "dev,prod", "eu, production"})
    void productionActivatedThroughSpringProfilesActiveFailsFast(String active) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.profiles.active", active);

        assertThatThrownBy(() -> new JwtConfig("", environment).jwtPublicKey())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(SETTING);
    }

    /** No substring matching: only the exact prod / production profiles count. */
    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "local", "preprod", "nonprod", "production-like"})
    void nonProductionProfilesKeepTheDevelopmentFallback(String profile) throws Exception {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profile);

        assertThat(new JwtConfig("", environment).jwtPublicKey()).isNotNull();
    }

    @Test
    void noProfileAndPlainUnitTestConstructionKeepTheDevelopmentFallback() throws Exception {
        assertThat(new JwtConfig("", new MockEnvironment()).jwtPublicKey()).isNotNull();
        assertThat(new JwtConfig("").jwtPublicKey()).isNotNull();
    }

    @Test
    void productionWithAConfiguredKeyUsesThatKey() throws Exception {
        PublicKey own = KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThat(new JwtConfig(pem(own), environment).jwtPublicKey()).isEqualTo(own);
    }

    @Test
    void applicationStartupFailsUnderProductionProfile() {
        assertThatThrownBy(() -> start("--spring.profiles.active=prod").close())
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(SETTING);
    }

    @Test
    void applicationStartupFailsWhenProductionComesFromAProfileGroupOrInclude() {
        assertThatThrownBy(() -> start("--spring.profiles.active=eu-live",
                "--spring.profiles.group.eu-live=production").close())
                .rootCause().hasMessageContaining(SETTING);
        assertThatThrownBy(() -> start("--spring.profiles.include=prod").close())
                .rootCause().hasMessageContaining(SETTING);
    }

    @Test
    void applicationStartsUnderDevelopmentProfile() {
        try (ConfigurableApplicationContext context = start("--spring.profiles.active=dev")) {
            assertThat(context.getBean(PublicKey.class)).isNotNull();
        }
    }

    private static ConfigurableApplicationContext start(String... args) {
        return new SpringApplicationBuilder(JwtConfig.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .run(args);
    }

    private static String pem(PublicKey key) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }
}
