package com.handigital.talenthiring.candidateservice.security;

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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bundled public key's private half is in the Git history, so under a
 * production profile JwtService must refuse every classpath key (the default
 * {@code keys/public_key.pem}, or one named explicitly with {@code classpath:})
 * instead of trusting tokens anyone can mint. Development and tests keep it.
 */
class JwtServiceProductionGuardTest {

    private static final String SETTING = "AUTH_JWT_PUBLIC_KEY";

    @ParameterizedTest
    @ValueSource(strings = {"keys/public_key.pem", "classpath:keys/public_key.pem", ""})
    void productionProfileRefusesTheBundledKey(String location) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThatThrownBy(() -> new JwtService(location, environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production mode requires " + SETTING)
                .hasMessageContaining("strictly prohibited in production");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "dev,prod", "eu, production"})
    void productionActivatedThroughSpringProfilesActiveFailsFast(String active) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("spring.profiles.active", active);

        assertThatThrownBy(() -> new JwtService("keys/public_key.pem", environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(SETTING);
    }

    /** No substring matching: only the exact prod / production profiles count. */
    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "local", "preprod", "nonprod", "production-like"})
    void nonProductionProfilesKeepTheDevelopmentFallback(String profile) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profile);

        assertThatCode(() -> new JwtService("keys/public_key.pem", environment)).doesNotThrowAnyException();
    }

    @Test
    void noProfileAndPlainUnitTestConstructionKeepTheDevelopmentFallback() {
        assertThatCode(() -> new JwtService("keys/public_key.pem", new MockEnvironment())).doesNotThrowAnyException();
        assertThatCode(JwtService::new).doesNotThrowAnyException();
        assertThatCode(() -> new JwtService("classpath:keys/public_key.pem")).doesNotThrowAnyException();
    }

    @Test
    void productionWithAConfiguredKeyStarts() throws Exception {
        PublicKey own = KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThatCode(() -> new JwtService(pem(own), environment)).doesNotThrowAnyException();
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
            assertThat(context.getBean(JwtService.class)).isNotNull();
        }
    }

    private static ConfigurableApplicationContext start(String... args) {
        return new SpringApplicationBuilder(JwtService.class)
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
