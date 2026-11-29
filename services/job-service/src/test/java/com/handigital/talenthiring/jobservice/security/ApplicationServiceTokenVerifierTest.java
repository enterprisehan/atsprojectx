package com.handigital.talenthiring.jobservice.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Application Service public key has no bundled fallback: missing or blank
 * configuration closes the /internal/** boundary, and only an explicitly
 * configured key (inline PEM or file path) verifies tokens. Keys are generated
 * per run — nothing here reads a committed key.
 */
class ApplicationServiceTokenVerifierTest {

    private static KeyPair applicationKeys;

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        applicationKeys = generator.generateKeyPair();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void missingOrBlankKey_closesTheBoundary(String configured) throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(configured);

        assertTrue(verifier.verify(token(applicationKeys.getPrivate(), ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE))
                .isEmpty());
    }

    @Test
    void inlinePemKey_grantsOnlyTheCandidateViewScope() throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(pem(applicationKeys));

        Optional<ServicePrincipal> result = verifier.verify(token(applicationKeys.getPrivate(),
                ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE + " auth.candidate-accounts:provision"));

        assertTrue(result.isPresent());
        assertEquals("tenant-a", result.get().tenantId());
        assertEquals(Set.of(ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE), result.get().scopes());
    }

    @Test
    void filePathKey_verifiesItsOwnTokens(@TempDir Path dir) throws Exception {
        Path keyFile = dir.resolve("application_service_token_public_key.pem");
        Files.writeString(keyFile, pem(applicationKeys), StandardCharsets.UTF_8);
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(keyFile.toString());

        assertTrue(verifier.verify(token(applicationKeys.getPrivate(), ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE))
                .isPresent());
    }

    @Test
    void missingKeyFile_failsStartup(@TempDir Path dir) {
        assertThrows(IllegalStateException.class,
                () -> new ApplicationServiceTokenVerifier(dir.resolve("absent.pem").toString()));
    }

    @Test
    void tokenWithLifetimeExceeding60Seconds_isRejected() throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(pem(applicationKeys));
        Instant now = Instant.now();
        String token = buildToken(applicationKeys.getPrivate(), ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE,
                "tenant-a", now, now.plusSeconds(61));

        assertTrue(verifier.verify(token).isEmpty());
    }

    @Test
    void expiredToken_isRejected() throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(pem(applicationKeys));
        Instant past = Instant.now().minusSeconds(120);
        String token = buildToken(applicationKeys.getPrivate(), ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE,
                "tenant-a", past, past.plusSeconds(30));

        assertTrue(verifier.verify(token).isEmpty());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void missingOrBlankTenantId_isRejected(String tenantId) throws Exception {
        ApplicationServiceTokenVerifier verifier = new ApplicationServiceTokenVerifier(pem(applicationKeys));
        Instant now = Instant.now();
        String token = buildToken(applicationKeys.getPrivate(), ApplicationServiceTokenVerifier.CANDIDATE_VIEW_SCOPE,
                tenantId, now, now.plusSeconds(60));

        assertTrue(verifier.verify(token).isEmpty());
    }

    private static String buildToken(PrivateKey key, String scope, String tenantId, Instant iat, Instant exp) {
        var builder = Jwts.builder()
                .issuer("application-service")
                .subject("application-service")
                .audience().add("job-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service")
                .claim("scope", scope)
                .issuedAt(Date.from(iat))
                .expiration(Date.from(exp))
                .signWith(key, Jwts.SIG.RS256);
        if (tenantId != null) {
            builder.claim("tenantId", tenantId);
        }
        return builder.compact();
    }

    private static String token(PrivateKey key, String scope) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("application-service")
                .subject("application-service")
                .audience().add("job-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service")
                .claim("scope", scope)
                .claim("tenantId", "tenant-a")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(60)))
                .signWith(key, Jwts.SIG.RS256)
                .compact();
    }

    private static String pem(KeyPair keys) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keys.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }
}
