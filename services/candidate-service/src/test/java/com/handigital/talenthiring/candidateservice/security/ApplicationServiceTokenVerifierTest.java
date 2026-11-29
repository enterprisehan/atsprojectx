package com.handigital.talenthiring.candidateservice.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Application Service public key has no bundled fallback: missing or blank
 * configuration closes the /internal/** boundary, and only an explicitly
 * configured key (inline PEM or file path) verifies tokens. Keys are generated
 * per run — nothing here reads a committed key.
 */
class ApplicationServiceTokenVerifierTest {

    private static KeyPair applicationKeys;
    private static KeyPair foreignKeys;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        applicationKeys = generator.generateKeyPair();
        foreignKeys = generator.generateKeyPair();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void missingOrBlankKey_closesTheBoundary(String configured) throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(configured);

        assertTrue(verifier.verify(token(applicationKeys.getPrivate(), ApplicationServiceTokenVerifier.ACCOUNT_CONTACT_SCOPE))
                .isEmpty());
    }

    @Test
    void inlinePemKey_verifiesItsOwnTokens_andGrantsOnlyTheAccountContactScope() throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(pem(applicationKeys));

        Optional<ServicePrincipal> result = verifier.verify(token(applicationKeys.getPrivate(),
                ApplicationServiceTokenVerifier.ACCOUNT_CONTACT_SCOPE + " auth.candidate-accounts:provision"));

        assertTrue(result.isPresent());
        assertEquals("tenant-a", result.get().tenantId());
        assertEquals(java.util.Set.of(ApplicationServiceTokenVerifier.ACCOUNT_CONTACT_SCOPE), result.get().scopes());
    }

    @Test
    void filePathKey_verifiesItsOwnTokens(@TempDir Path dir) throws Exception {
        Path keyFile = dir.resolve("application_service_token_public_key.pem");
        Files.writeString(keyFile, pem(applicationKeys), StandardCharsets.UTF_8);
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(keyFile.toString());

        assertTrue(verifier.verify(token(applicationKeys.getPrivate(), ApplicationServiceTokenVerifier.ACCOUNT_CONTACT_SCOPE))
                .isPresent());
    }

    @Test
    void configuredKey_rejectsTokensSignedByAnyOtherKey() throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(pem(applicationKeys));

        assertTrue(verifier.verify(token(foreignKeys.getPrivate(), ApplicationServiceTokenVerifier.ACCOUNT_CONTACT_SCOPE))
                .isEmpty());
    }

    @Test
    void missingKeyFile_failsStartup(@TempDir Path dir) {
        String absent = dir.resolve("absent.pem").toString();

        assertThrows(IllegalStateException.class, () -> new ApplicationServiceTokenVerifier(absent));
    }

    @Test
    void classpathReferences_areNotABundledFallback() {
        // Treated as a plain file path, which does not exist (or, on Windows, is not
        // even a legal path): either way startup fails instead of loading a bundled key.
        assertThrows(Exception.class,
                () -> new ApplicationServiceTokenVerifier("classpath:keys/application_service_token_public_key.pem"));
        assertNull(getClass().getClassLoader().getResource("keys/application_service_token_public_key.pem"),
                "no Application Service public key may be bundled in candidate-service");
    }

    @Test
    void applicationYaml_defaultsTheKeyToEmpty() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml"));

        Object raw = sources.stream()
                .map(source -> source.getProperty("application-service.service-token.public-key"))
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        assertEquals("${APPLICATION_SERVICE_TOKEN_PUBLIC_KEY:}", String.valueOf(raw));
    }

    private static String token(PrivateKey signingKey, String scope) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("application-service")
                .subject("application-service")
                .audience().add("candidate-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service")
                .claim("scope", scope)
                .claim("tenantId", "tenant-a")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(Duration.ofSeconds(60))))
                .signWith(signingKey, Jwts.SIG.RS256)
                .compact();
    }

    private static String pem(KeyPair keys) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(keys.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }
}
