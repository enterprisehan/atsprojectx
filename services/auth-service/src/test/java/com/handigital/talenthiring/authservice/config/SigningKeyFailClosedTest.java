package com.handigital.talenthiring.authservice.config;

import com.handigital.talenthiring.authservice.security.ApplicationServiceTokenVerifier;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Stage A1: every signing key, service-token key and development secret fails closed.
 * Nothing is inferred from profile names: without AUTH_INSECURE_DEVELOPMENT_MODE=true a
 * deployment under any profile (none, staging, k8s, eu-live, prod...) must configure real,
 * valid, non-exposed keys or it does not start.
 */
class SigningKeyFailClosedTest {

    static MockEnvironment profile(String profile) {
        MockEnvironment environment = new MockEnvironment();
        if (!profile.isEmpty()) {
            environment.setActiveProfiles(profile.split(","));
        }
        return environment;
    }

    static MockEnvironment developmentMode(String... profiles) {
        MockEnvironment environment = new MockEnvironment().withProperty("auth.insecure-development-mode", "true");
        environment.setActiveProfiles(profiles);
        return environment;
    }

    static KeyPair rsa(int bits) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(bits);
        return generator.generateKeyPair();
    }

    static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    static String privatePem(KeyPair pair) {
        return pem("PRIVATE KEY", pair.getPrivate().getEncoded());
    }

    static String publicPem(KeyPair pair) {
        return pem("PUBLIC KEY", pair.getPublic().getEncoded());
    }

    static String classpath(String resource) throws Exception {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static Path write(Path dir, String name, String content) throws Exception {
        return Files.writeString(dir.resolve(name), content);
    }

    @Nested
    class MissingKeys {

        @ParameterizedTest
        @ValueSource(strings = {"", "default", "dev", "test", "staging", "k8s", "eu-live", "preprod", "nonprod", "prod", "production", "staging,eu"})
        void jwtPrivateKeyIsRequiredUnderEveryProfile(String profile) {
            assertThatThrownBy(() -> new JwtConfig("", "", profile(profile)).jwtPrivateKey())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("AUTH_JWT_PRIVATE_KEY is not configured")
                    .hasMessageContaining("AUTH_INSECURE_DEVELOPMENT_MODE=true");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "staging", "k8s", "prod"})
        void jwtPublicKeyIsRequiredUnderEveryProfile(String profile) {
            assertThatThrownBy(() -> new JwtConfig("", "", profile(profile)).jwtPublicKey())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("AUTH_JWT_PUBLIC_KEY is not configured");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "staging", "k8s", "eu-live", "production"})
        void serviceTokenKeyIsRequiredUnderEveryProfile(String profile) {
            assertThatThrownBy(() -> new ServiceTokenKeyConfig().serviceTokenSigningKey("", profile(profile)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("AUTH_SERVICE_TOKEN_PRIVATE_KEY is not configured");
        }

        @Test
        void outsideSpringThereIsNoImplicitDevelopmentFallback() {
            assertThatThrownBy(() -> new JwtConfig("", "", null).jwtPrivateKey())
                    .hasMessageContaining("AUTH_JWT_PRIVATE_KEY is not configured");
            assertThatThrownBy(() -> new ServiceTokenKeyConfig().serviceTokenSigningKey("", null))
                    .hasMessageContaining("AUTH_SERVICE_TOKEN_PRIVATE_KEY is not configured");
        }

        @Test
        void explicitFalseIsFailClosedToo() {
            MockEnvironment environment = new MockEnvironment().withProperty("auth.insecure-development-mode", "false");
            assertThatThrownBy(() -> new JwtConfig("", "", environment).jwtPrivateKey())
                    .hasMessageContaining("AUTH_JWT_PRIVATE_KEY is not configured");
        }

        /** A real Spring Boot startup under a custom profile, with application.yaml's defaults, stops. */
        @Test
        void aRealStartupUnderACustomProfileWithoutKeysFails() {
            assertThatThrownBy(() -> new SpringApplicationBuilder(JwtConfig.class)
                    .web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF).logStartupInfo(false)
                    .run("--spring.profiles.active=eu-live").close())
                    .rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("AUTH_JWT_PRIVATE_KEY is not configured");
        }
    }

    @Nested
    class DevelopmentMode {

        @Test
        void explicitDevelopmentModeAllowsTheBundledTestKeys() throws Exception {
            JwtConfig config = new JwtConfig("", "", developmentMode());
            PrivateKey privateKey = config.jwtPrivateKey();
            PublicKey publicKey = config.jwtPublicKey();
            assertThat(config.jwtKeyRing(privateKey, publicKey).signingKeyId()).startsWith("rsa-");
            assertThat(new ServiceTokenKeyConfig().serviceTokenSigningKey("", developmentMode("dev")).key()).isNotNull();
        }

        @ParameterizedTest
        @ValueSource(strings = {"yes", "1", "on", "TRUE ish", "enabled"})
        void anythingButExactlyTrueOrFalseStopsStartup(String value) {
            MockEnvironment environment = new MockEnvironment().withProperty("auth.insecure-development-mode", value);
            assertThatThrownBy(() -> BundledKeyPolicy.developmentModeEnabled(environment))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("must be exactly true or false");
        }

        @ParameterizedTest
        @ValueSource(strings = {"prod", "production"})
        void developmentModeWithAProductionProfileStopsStartup(String production) {
            assertThatThrownBy(() -> new JwtConfig("", "", developmentMode(production)).jwtPrivateKey())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("cannot be combined with a production profile");
        }

        @Test
        void developmentModeWithProductionFromAProfileGroupStopsARealStartup() {
            assertThatThrownBy(() -> new SpringApplicationBuilder(JwtConfig.class)
                    .web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF).logStartupInfo(false)
                    .run("--spring.profiles.active=eu-live", "--spring.profiles.group.eu-live=prod",
                            "--auth.insecure-development-mode=true").close())
                    .rootCause()
                    .hasMessageContaining("cannot be combined with a production profile");
        }

        @Test
        void bundledKeysMatchTheExposedKeyList() throws Exception {
            PublicKey jwt = KeyMaterial.parsePublicKey(classpath("keys/public_key.pem"), "jwt");
            PublicKey serviceToken = KeyMaterial.publicKeyOf(KeyMaterial.parsePrivateKey(
                    classpath("keys/auth_service_token_private_key.pem"), "st"), "st");
            assertThat(KeyMaterial.EXPOSED_KEYS).containsKeys(KeyMaterial.fingerprint(jwt), KeyMaterial.fingerprint(serviceToken));
        }

        /**
         * Every key committed elsewhere in the repository that Auth could be configured to trust
         * is denylisted too (checked against the sibling services' files when they are present).
         */
        @ParameterizedTest
        @ValueSource(strings = {
                "../application-service/src/main/resources/keys/application_service_token_public_key.pem",
                "../offer-service/src/main/resources/keys/offer_service_public_key.pem",
                "../notification-service/src/main/resources/keys/notification_service_token_public_key.pem"})
        void siblingServicesCommittedKeysAreDenylisted(String sibling) throws Exception {
            Path file = Path.of(sibling);
            org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(file), "sibling service not checked out");
            PublicKey key = KeyMaterial.parsePublicKey(Files.readString(file), sibling);
            assertThat(KeyMaterial.EXPOSED_KEYS).containsKey(KeyMaterial.fingerprint(key));
            assertThatThrownBy(() -> new NotificationServiceKeyConfig()
                    .notificationServiceVerificationKey(file.toString(), profile("staging")))
                    .hasMessageContaining("publicly known");
        }
    }

    @Nested
    class ExposedKeys {

        @ParameterizedTest
        @ValueSource(strings = {"", "staging", "k8s", "prod"})
        void aCommittedKeyConfiguredExplicitlyIsRefused(String profile, @TempDir Path dir) throws Exception {
            Path privateKey = write(dir, "private.pem", classpath("keys/private_key.pem"));
            Path publicKey = write(dir, "public.pem", classpath("keys/public_key.pem"));
            Path serviceKey = write(dir, "service.pem", classpath("keys/auth_service_token_private_key.pem"));

            assertThatThrownBy(() -> new JwtConfig(privateKey.toString(), publicKey.toString(), profile(profile)).jwtPrivateKey())
                    .hasMessageContaining("AUTH_JWT_PRIVATE_KEY is the committed user access/refresh JWT development key")
                    .hasMessageContaining("publicly known");
            assertThatThrownBy(() -> new JwtConfig(privateKey.toString(), publicKey.toString(), profile(profile)).jwtPublicKey())
                    .hasMessageContaining("publicly known");
            assertThatThrownBy(() -> new ServiceTokenKeyConfig().serviceTokenSigningKey(serviceKey.toString(), profile(profile)))
                    .hasMessageContaining("AUTH_SERVICE_TOKEN_PRIVATE_KEY is the committed Auth Service service-token development key");
        }

        @Test
        void aCommittedKeyIsAcceptedOnlyInDevelopmentMode(@TempDir Path dir) throws Exception {
            Path privateKey = write(dir, "private.pem", classpath("keys/private_key.pem"));
            assertThat(new JwtConfig(privateKey.toString(), "", developmentMode()).jwtPrivateKey()).isNotNull();
        }

        @Test
        void inboundServiceTokenVerifiersRefuseCommittedPublicKeys() throws Exception {
            String exposed = classpath("keys/public_key.pem");
            assertThatThrownBy(() -> new ApplicationServiceTokenVerifier(exposed))
                    .hasMessageContaining("APPLICATION_SERVICE_TOKEN_PUBLIC_KEY is the committed");
            assertThatCode(() -> new ApplicationServiceTokenVerifier(exposed, developmentMode())).doesNotThrowAnyException();
            assertThatThrownBy(() -> new NotificationServiceKeyConfig().notificationServiceVerificationKey(exposed, profile("staging")))
                    .hasMessageContaining("NOTIFICATION_SERVICE_JWT_PUBLIC_KEY is the committed");
        }
    }

    @Nested
    class ConfiguredKeys {

        @ParameterizedTest
        @ValueSource(strings = {"", "staging", "k8s", "prod", "production"})
        void freshKeysWorkUnderAnyProfileWithoutDevelopmentMode(String profile, @TempDir Path dir) throws Exception {
            KeyPair pair = rsa(2048);
            Path privateKey = write(dir, "private.pem", privatePem(pair));
            Path publicKey = write(dir, "public.pem", publicPem(pair));
            JwtConfig fromFiles = new JwtConfig(privateKey.toString(), publicKey.toString(), profile(profile));
            JwtConfig inline = new JwtConfig(privatePem(pair), publicPem(pair), profile(profile));

            assertThat(fromFiles.jwtKeyRing(fromFiles.jwtPrivateKey(), fromFiles.jwtPublicKey()).signingKeyId())
                    .isEqualTo(JwtKeyRing.keyId(pair.getPublic()));
            assertThat(inline.jwtPublicKey()).isEqualTo(pair.getPublic());
            assertThat(new ServiceTokenKeyConfig().serviceTokenSigningKey(privateKey.toString(), profile(profile)).key())
                    .isEqualTo(pair.getPrivate());
        }

        @Test
        void thePublicKeyIsDerivedWhenOnlyThePrivateKeyIsConfigured() throws Exception {
            KeyPair pair = rsa(2048);
            JwtConfig config = new JwtConfig(privatePem(pair), "", profile("staging"));
            assertThat(config.jwtPublicKey()).isEqualTo(pair.getPublic());
        }

        @Test
        void aMismatchedPairStopsStartup() throws Exception {
            KeyPair signing = rsa(2048);
            KeyPair other = rsa(2048);
            JwtConfig config = new JwtConfig(privatePem(signing), publicPem(other), profile("staging"));

            assertThatThrownBy(() -> config.jwtKeyRing(config.jwtPrivateKey(), config.jwtPublicKey()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("AUTH_JWT_PUBLIC_KEY is not the public half of AUTH_JWT_PRIVATE_KEY");
        }
    }

    @Nested
    class InvalidKeys {

        @Test
        void garbageBase64() {
            assertThatThrownBy(() -> new JwtConfig("-----BEGIN PRIVATE KEY-----\nnot base64 !!\n-----END PRIVATE KEY-----", "",
                    profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("AUTH_JWT_PRIVATE_KEY is not an RSA private key (BEGIN PRIVATE KEY) (invalid base64)");
        }

        @Test
        void validBase64ThatIsNotAKey() {
            String pem = pem("PRIVATE KEY", "definitely not a DER key structure".getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> new JwtConfig(pem, "", profile("staging")).jwtPrivateKey())
                    .hasMessage("AUTH_JWT_PRIVATE_KEY is not a valid RSA private key.");
        }

        @Test
        void publicKeyWhereAPrivateKeyIsRequired() throws Exception {
            String publicPem = publicPem(rsa(2048));
            assertThatThrownBy(() -> new JwtConfig(publicPem, "", profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("contains a public key where a private key is required");
            assertThatThrownBy(() -> new ServiceTokenKeyConfig().serviceTokenSigningKey(publicPem, profile("staging")))
                    .hasMessageContaining("AUTH_SERVICE_TOKEN_PRIVATE_KEY contains a public key");
        }

        @Test
        void privateKeyWhereAPublicKeyIsRequiredIsRefusedWithoutEchoingIt() throws Exception {
            KeyPair pair = rsa(2048);
            String privatePem = privatePem(pair);
            String body = privatePem.lines().skip(1).findFirst().orElseThrow();
            assertThatThrownBy(() -> new JwtConfig(privatePem, privatePem, profile("staging")).jwtPublicKey())
                    .hasMessageContaining("AUTH_JWT_PUBLIC_KEY contains a private key where a public key is required")
                    .hasMessageNotContaining(body);
            assertThatThrownBy(() -> new ApplicationServiceTokenVerifier(privatePem))
                    .hasMessageContaining("contains a private key");
        }

        @Test
        void pkcs1AndEncryptedKeysGetActionableMessages() {
            assertThatThrownBy(() -> new JwtConfig("-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----", "",
                    profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("PKCS#1");
            assertThatThrownBy(() -> new JwtConfig("-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----", "",
                    profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("encrypted private key");
        }

        @Test
        void nonRsaKeysAreRefused() throws Exception {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair ec = generator.generateKeyPair();
            assertThatThrownBy(() -> new JwtConfig(privatePem(ec), "", profile("staging")).jwtPrivateKey())
                    .hasMessage("AUTH_JWT_PRIVATE_KEY is not a valid RSA private key.");
            assertThatThrownBy(() -> new JwtConfig("", publicPem(ec), developmentMode()).jwtPublicKey())
                    .hasMessage("AUTH_JWT_PUBLIC_KEY is not a valid RSA public key.");
        }

        @Test
        void weakRsaKeysAreRefused() throws Exception {
            KeyPair weak = rsa(1024);
            assertThatThrownBy(() -> new JwtConfig(privatePem(weak), "", profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("at least 2048 bits");
            assertThatThrownBy(() -> new ServiceTokenKeyConfig().serviceTokenSigningKey(privatePem(weak), profile("staging")))
                    .hasMessageContaining("at least 2048 bits");
            assertThatThrownBy(() -> new ApplicationServiceTokenVerifier(publicPem(weak)))
                    .hasMessageContaining("at least 2048 bits");
        }

        @Test
        void missingOrEmptyFiles(@TempDir Path dir) throws Exception {
            Path empty = write(dir, "empty.pem", "  \n");
            assertThatThrownBy(() -> new JwtConfig(dir.resolve("absent.pem").toString(), "", profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("neither inline PEM nor an existing file");
            assertThatThrownBy(() -> new JwtConfig(empty.toString(), "", profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("points at an empty file");
            assertThatThrownBy(() -> new JwtConfig(dir.toString(), "", profile("staging")).jwtPrivateKey())
                    .hasMessageContaining("neither inline PEM nor an existing file");
        }

        /** A key body pasted without its PEM armour is treated as a path, and must not be echoed. */
        @Test
        void aPastedKeyBodyIsNeverEchoed() throws Exception {
            String body = Base64.getEncoder().encodeToString(rsa(2048).getPrivate().getEncoded());
            assertThatThrownBy(() -> new JwtConfig(body, "", profile("staging")).jwtPrivateKey())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining(body.substring(0, 40));
            assertThatThrownBy(() -> new ServiceTokenKeyConfig().serviceTokenSigningKey(body, profile("staging")))
                    .hasMessageNotContaining(body.substring(0, 40));
        }
    }

    @Nested
    class DevelopmentSecrets {

        @ParameterizedTest
        @ValueSource(strings = {"", "staging", "k8s", "eu-live", "prod"})
        void theActivationLinkSecretDefaultIsRefusedOutsideDevelopmentMode(String profile) {
            String developmentDefault = yamlDefault("auth.candidate.activation-link-secret");
            assertThat(developmentDefault).startsWith(BundledKeyPolicy.DEVELOPMENT_SECRET_PREFIX);

            assertThatThrownBy(() -> new BundledSecretGuard(profile(profile), developmentDefault))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("AUTH_CANDIDATE_ACTIVATION_LINK_SECRET is still the local-development-... default")
                    .hasMessageNotContaining(developmentDefault);
            assertThatCode(() -> new BundledSecretGuard(profile(profile), "a-real-secret-from-the-secret-store-0123456789"))
                    .doesNotThrowAnyException();
        }

        @Test
        void theDefaultIsAcceptedInDevelopmentMode() {
            assertThatCode(() -> new BundledSecretGuard(developmentMode(), yamlDefault("auth.candidate.activation-link-secret")))
                    .doesNotThrowAnyException();
        }

        @Test
        void developmentModeDefaultsToOffInApplicationYaml() {
            assertThat(yamlDefault("auth.insecure-development-mode")).isEqualTo("false");
        }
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
