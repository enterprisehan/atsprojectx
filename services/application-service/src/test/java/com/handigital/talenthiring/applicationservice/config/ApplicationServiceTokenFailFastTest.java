package com.handigital.talenthiring.applicationservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The bundled service-token key and the development token secret are in the
 * Git history, so a production profile must refuse them; development and tests
 * keep them. Access-token verification is covered by JwtConfigProductionGuardTest.
 */
class ApplicationServiceTokenFailFastTest {

    private static MockEnvironment profile(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void serviceTokenKeyConfig_inProductionWithoutPrivateKey_failsFast(String production) {
        ServiceTokenKeyConfig config = new ServiceTokenKeyConfig();

        assertThatThrownBy(() -> config.serviceTokenSigningKey("", profile(production)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production mode requires APPLICATION_SERVICE_TOKEN_PRIVATE_KEY")
                .hasMessageContaining("Fallback to bundled development key is strictly prohibited");
    }

    @Test
    void serviceTokenKeyConfig_productionActivatedThroughSpringProfilesActive_failsFast() {
        MockEnvironment environment = new MockEnvironment().withProperty("spring.profiles.active", "dev,prod");

        assertThatThrownBy(() -> new ServiceTokenKeyConfig().serviceTokenSigningKey("", environment))
                .hasMessageContaining("APPLICATION_SERVICE_TOKEN_PRIVATE_KEY");
    }

    /** No substring matching: only the exact prod / production profiles count. */
    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "preprod", "nonprod"})
    void serviceTokenKeyConfig_inNonProductionProfile_fallsBackToBundledDevKey(String nonProduction) throws Exception {
        ServiceTokenKeyConfig config = new ServiceTokenKeyConfig();

        ServiceTokenKeyConfig.ServiceTokenSigningKey signingKey = config.serviceTokenSigningKey("", profile(nonProduction));
        assertThat(signingKey).isNotNull();
        assertThat(signingKey.key()).isNotNull();
        assertThat(config.serviceTokenSigningKey("").key()).isNotNull();
    }

    @Test
    void serviceTokenKeyConfig_inProductionWithConfiguredKey_usesIt(@TempDir Path dir) throws Exception {
        Path key = copy(ServiceTokenKeyConfig.DEV_RESOURCE, dir);

        assertThat(new ServiceTokenKeyConfig().serviceTokenSigningKey(key.toString(), profile("prod")).key())
                .isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void offerServiceKeyConfig_inProductionWithoutPublicKey_failsFast(String production) {
        OfferServiceKeyConfig config = new OfferServiceKeyConfig();

        assertThatThrownBy(() -> config.offerServiceVerificationKey("", profile(production)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production mode requires OFFER_SERVICE_JWT_PUBLIC_KEY")
                .hasMessageContaining("Fallback to bundled development key is strictly prohibited");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "preprod", "nonprod"})
    void offerServiceKeyConfig_inNonProductionProfile_fallsBackToBundledDevKey(String nonProduction) throws Exception {
        OfferServiceKeyConfig config = new OfferServiceKeyConfig();

        OfferServiceKeyConfig.OfferServiceVerificationKey verificationKey =
                config.offerServiceVerificationKey("", profile(nonProduction));
        assertThat(verificationKey).isNotNull();
        assertThat(verificationKey.key()).isNotNull();
        assertThat(new ClassPathResource(OfferServiceKeyConfig.DEV_RESOURCE).exists()).isTrue();
    }


    @Test
    void offerServiceKeyConfig_inProductionWithConfiguredKey_usesIt() throws Exception {
        java.security.PublicKey own = java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + java.util.Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(own.getEncoded())
                + "\n-----END PUBLIC KEY-----\n";

        assertThat(new OfferServiceKeyConfig().offerServiceVerificationKey(pem, profile("prod")).key()).isEqualTo(own);
    }

    @Test
    void publicTokenSecret_developmentDefaultIsRefusedInProduction() {
        String developmentDefault = yamlDefault("application.public-token.secret");
        assertThat(developmentDefault).startsWith(BundledKeyPolicy.DEVELOPMENT_SECRET_PREFIX);

        assertThatThrownBy(() -> new BundledSecretGuard(profile("prod"), developmentDefault))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Production mode requires APPLICATION_PUBLIC_TOKEN_SECRET")
                .hasMessageNotContaining(developmentDefault);
        assertThatCode(() -> new BundledSecretGuard(profile("dev"), developmentDefault)).doesNotThrowAnyException();
        assertThatCode(() -> new BundledSecretGuard(profile("prod"), "a-real-secret-from-the-secret-store-0123456789"))
                .doesNotThrowAnyException();
    }

    private static Path copy(String resource, Path dir) throws Exception {
        Path target = dir.resolve(Path.of(resource).getFileName());
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            Files.copy(in, target);
        }
        return target;
    }

    /** The default after ':' in application.yaml's "${VAR:default}" for {@code property}. */
    static String yamlDefault(String property) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        String raw = yaml.getObject().getProperty(property);
        assertThat(raw).as(property).startsWith("${").endsWith("}").contains(":");
        return raw.substring(raw.indexOf(':') + 1, raw.length() - 1);
    }
}
