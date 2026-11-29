package com.handigital.talenthiring.documentservice.security;

import com.handigital.talenthiring.documentservice.testsupport.ServiceTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * F10: the internal resume upload is OFF by default; switched on, a missing or
 * unusable Application Service public key fails startup in EVERY profile, and
 * the failure never echoes the configured value. Keys are generated per run.
 */
class InternalResumeUploadFeatureFlagTest {

    private static final KeyPair KEYS = ServiceTokens.rsa();
    private static final String KEY_PROPERTY = "application-service.service-token.public-key";
    private static final String FLAG = "document.internal-resume-upload.enabled";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ApplicationServiceTokenVerifier.class);

    @Test
    void applicationYaml_defaultsTheFeatureToOff() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        assertThat(yaml.getObject().getProperty(FLAG)).isEqualTo("${INTERNAL_RESUME_UPLOAD_ENABLED:false}");
    }

    @Test
    void disabledWithoutAKey_starts() {
        runner.run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues(FLAG + "=false").run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "dev", "local", "test", "prod", "production"})
    void enabledWithoutAKey_failsStartupInEveryProfile(String profile) {
        runner.withPropertyValues(FLAG + "=true", "spring.profiles.active=" + profile)
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause()
                        .hasMessageContaining(FLAG + "=true requires APPLICATION_SERVICE_TOKEN_PUBLIC_KEY"));
    }

    @Test
    void enabledWithABlankKey_failsStartup() {
        runner.withPropertyValues(FLAG + "=true", KEY_PROPERTY + "=   ")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void enabledWithAValidKey_starts() {
        runner.withPropertyValues(FLAG + "=true", KEY_PROPERTY + "=" + ServiceTokens.pem(KEYS.getPublic()))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void malformedKey_failsStartup_withoutEchoingIt(boolean enabled) {
        String garbage = "-----BEGIN PUBLIC KEY-----\nTUFMRk9STUVELUtFWS1DQU5BUlk=\n-----END PUBLIC KEY-----";
        runner.withPropertyValues(FLAG + "=" + enabled, KEY_PROPERTY + "=" + garbage)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootCause(context.getStartupFailure())).hasMessageContaining("not a valid RSA public key");
                    assertThat(allMessages(context.getStartupFailure())).doesNotContain("TUFMRk9STUVELUtFWS1DQU5BUlk");
                });
    }

    @Test
    void privateKeyPem_isRefused_withoutEchoingIt() throws Exception {
        // A key generated for this run; the source holds no PEM block, only its type.
        String type = "PRIVATE KEY";
        String privatePem = "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPrivate().getEncoded())
                + "\n-----END " + type + "-----\n";
        String body = Base64.getEncoder().encodeToString(KEYS.getPrivate().getEncoded()).substring(0, 40);

        runner.withPropertyValues(FLAG + "=true", KEY_PROPERTY + "=" + privatePem)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(rootCause(context.getStartupFailure())).hasMessageContaining("holds a private key");
                    assertThat(allMessages(context.getStartupFailure())).doesNotContain(body);
                });
    }

    @Test
    void keyShorterThan2048Bits_failsStartup() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        String weak = ServiceTokens.pem(generator.generateKeyPair().getPublic());

        runner.withPropertyValues(FLAG + "=true", KEY_PROPERTY + "=" + weak)
                .run(context -> assertThat(rootCause(context.getStartupFailure())).hasMessageContaining("2048"));
    }

    @Test
    void missingKeyFile_failsStartup_withoutEchoingThePath(@TempDir Path dir) {
        String path = dir.resolve("secret-location-canary.pem").toString();

        runner.withPropertyValues(FLAG + "=true", KEY_PROPERTY + "=" + path)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(allMessages(context.getStartupFailure())).doesNotContain("secret-location-canary");
                });
    }

    @Test
    void keyFile_isAccepted(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("application_service_token_public_key.pem");
        Files.writeString(file, ServiceTokens.pem(KEYS.getPublic()));

        runner.withPropertyValues(FLAG + "=true", KEY_PROPERTY + "=" + file)
                .run(context -> assertThat(context).hasNotFailed());
    }

    private static Throwable rootCause(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    private static String allMessages(Throwable throwable) {
        StringBuilder messages = new StringBuilder();
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            messages.append(current).append('\n');
            if (current.getCause() == current) {
                break;
            }
        }
        return messages.toString();
    }
}
