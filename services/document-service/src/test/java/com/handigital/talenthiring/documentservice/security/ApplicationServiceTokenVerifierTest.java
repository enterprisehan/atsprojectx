package com.handigital.talenthiring.documentservice.security;

import com.handigital.talenthiring.documentservice.testsupport.ServiceTokens;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Document Service's verifier for Application Service tokens: the
 * job-service / candidate-service contract (RS256 only, iss = sub =
 * application-service, aud = document-service, type = service, jti, at most
 * 60 s, a tenantId) plus the owner binding — eventId must be a canonical
 * UUID, and it becomes the principal's applicationId. Only the
 * application-resume scope is ever granted. Keys are generated per run.
 */
class ApplicationServiceTokenVerifierTest {

    private static final KeyPair APPLICATION_KEYS = ServiceTokens.rsa();
    private static final KeyPair FOREIGN_KEYS = ServiceTokens.rsa();
    private static final String TENANT = "tenant-a";

    private final UUID applicationId = UUID.randomUUID();

    private ApplicationServiceTokenVerifier verifier() throws Exception {
        return new ApplicationServiceTokenVerifier(ServiceTokens.pem(APPLICATION_KEYS.getPublic()));
    }

    private ServiceTokens.Builder token() {
        return ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), TENANT, applicationId);
    }

    // ------------------------------------------------------------- key config

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void missingOrBlankKey_closesTheBoundary(String configured) throws Exception {
        assertThat(new ApplicationServiceTokenVerifier(configured).verify(token().build())).isEmpty();
    }

    @Test
    void filePathKey_verifiesItsOwnTokens(@TempDir Path dir) throws Exception {
        Path keyFile = dir.resolve("application_service_token_public_key.pem");
        Files.writeString(keyFile, ServiceTokens.pem(APPLICATION_KEYS.getPublic()), StandardCharsets.UTF_8);

        assertThat(new ApplicationServiceTokenVerifier(keyFile.toString()).verify(token().build())).isPresent();
    }

    @Test
    void missingKeyFile_failsStartup(@TempDir Path dir) {
        assertThatThrownBy(() -> new ApplicationServiceTokenVerifier(dir.resolve("absent.pem").toString()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void classpathReference_isNotABundledFallback() {
        // Treated as a plain file path, which does not exist (or, on Windows, is not
        // even a legal path): either way startup fails instead of loading a bundled key.
        assertThatThrownBy(() -> new ApplicationServiceTokenVerifier("classpath:keys/public_key.pem"))
                .isInstanceOf(Exception.class);
        assertThat(getClass().getClassLoader().getResource("keys/application_service_token_public_key.pem"))
                .as("no Application Service public key may be bundled in document-service")
                .isNull();
    }

    @Test
    void applicationYaml_defaultsTheKeyToEmpty_neverABundledKey() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        assertThat(yaml.getObject().getProperty("application-service.service-token.public-key"))
                .isEqualTo("${APPLICATION_SERVICE_TOKEN_PUBLIC_KEY:}");
    }

    // ----------------------------------------------------------- valid token

    @Test
    void validToken_bindsTenantAndApplication_andGrantsOnlyTheResumeScope() throws Exception {
        Optional<ServicePrincipal> principal = verifier().verify(token()
                .scope(ServiceTokens.SCOPE + " candidate.account-contact:read job.candidate-view:read")
                .build());

        assertThat(principal).isPresent();
        assertThat(principal.get().serviceName()).isEqualTo("application-service");
        assertThat(principal.get().tenantId()).isEqualTo(TENANT);
        assertThat(principal.get().applicationId()).isEqualTo(applicationId);
        assertThat(principal.get().scopes()).isEqualTo(Set.of(ServiceTokens.SCOPE));
    }

    @Test
    void anUnrelatedScopeOnly_authenticatesWithNoScopeAtAll() throws Exception {
        Optional<ServicePrincipal> principal = verifier().verify(token().scope("candidate.account-contact:read").build());

        assertThat(principal).isPresent();
        assertThat(principal.get().scopes()).isEmpty();
    }

    @Test
    void missingScope_grantsNothing() throws Exception {
        assertThat(verifier().verify(token().scope(null).build())).hasValueSatisfying(
                principal -> assertThat(principal.scopes()).isEmpty());
    }

    // ------------------------------------------------------ claim rejections

    @Test
    void wrongIssuer_isRejected() throws Exception {
        assertThat(verifier().verify(token().issuer("offer-service").build())).isEmpty();
    }

    @Test
    void wrongSubject_isRejected() throws Exception {
        assertThat(verifier().verify(token().subject("offer-service").build())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"job-service", "candidate-service", "auth-service", "notification-service"})
    void tokenIssuedForAnotherService_isRejected(String audience) throws Exception {
        assertThat(verifier().verify(token().audience(audience).build())).isEmpty();
    }

    @Test
    void missingAudience_isRejected() throws Exception {
        assertThat(verifier().verify(token().audience(null).build())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"access", "refresh", "SERVICE", ""})
    void wrongTokenType_isRejected(String type) throws Exception {
        assertThat(verifier().verify(token().type(type).build())).isEmpty();
    }

    @Test
    void missingJti_isRejected() throws Exception {
        assertThat(verifier().verify(token().jti(null).build())).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void missingOrBlankTenant_isRejected(String tenantId) throws Exception {
        assertThat(verifier().verify(token().tenantId(tenantId).build())).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "app-1", "1-1-1-1-1", "123", "../other", "*",
            "3F2504E0-4F89-11D3-9A0C-0305E82C3301", "{3f2504e0-4f89-11d3-9a0c-0305e82c3301}",
            " 3f2504e0-4f89-11d3-9a0c-0305e82c3301", "3f2504e0-4f89-11d3-9a0c-0305e82c3301 "})
    void missingOrNonCanonicalEventId_isRejected(String eventId) throws Exception {
        assertThat(verifier().verify(token().eventId(eventId).build())).isEmpty();
    }

    @Test
    void expiredToken_isRejected() throws Exception {
        assertThat(verifier().verify(token().issuedAt(Instant.now().minusSeconds(120))
                .lifetime(Duration.ofSeconds(30)).build())).isEmpty();
    }

    @Test
    void lifetimeOver60Seconds_isRejected() throws Exception {
        assertThat(verifier().verify(token().lifetime(Duration.ofSeconds(61)).build())).isEmpty();
    }

    @Test
    void issuedInTheFuture_isRejected() throws Exception {
        assertThat(verifier().verify(token().issuedAt(Instant.now().plusSeconds(120)).build())).isEmpty();
    }

    @Test
    void missingIssuedAt_isRejected() throws Exception {
        String noIat = Jwts.builder()
                .issuer("application-service").subject("application-service")
                .audience().add("document-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", ServiceTokens.SCOPE)
                .claim("tenantId", TENANT).claim("eventId", applicationId.toString())
                .expiration(Date.from(Instant.now().plusSeconds(30)))
                .signWith(APPLICATION_KEYS.getPrivate(), Jwts.SIG.RS256)
                .compact();

        assertThat(verifier().verify(noIat)).isEmpty();
    }

    // -------------------------------------------------- signature and alg

    @Test
    void tokenSignedWithAnUnapprovedKey_isRejected() throws Exception {
        String foreign = ServiceTokens.builder(FOREIGN_KEYS.getPrivate(), TENANT, applicationId).build();

        assertThat(verifier().verify(foreign)).isEmpty();
    }

    @Test
    void tamperedPayload_isRejected() throws Exception {
        String[] parts = token().build().split("\\.");
        String otherPayload = token().tenantId("tenant-b").build().split("\\.")[1];

        assertThat(verifier().verify(parts[0] + "." + otherPayload + "." + parts[2])).isEmpty();
    }

    @Test
    void algorithmConfusion_hs256KeyedWithThePublicKey_isRejected() throws Exception {
        String hs256 = Jwts.builder()
                .issuer("application-service").subject("application-service")
                .audience().add("document-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", ServiceTokens.SCOPE)
                .claim("tenantId", TENANT).claim("eventId", applicationId.toString())
                .issuedAt(new Date()).expiration(Date.from(Instant.now().plusSeconds(30)))
                .signWith(Keys.hmacShaKeyFor(APPLICATION_KEYS.getPublic().getEncoded()), Jwts.SIG.HS256)
                .compact();

        assertThat(verifier().verify(hs256)).isEmpty();
    }

    @Test
    void unsignedAlgNoneToken_isRejected() throws Exception {
        String unsigned = Jwts.builder()
                .issuer("application-service").subject("application-service")
                .audience().add("document-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", ServiceTokens.SCOPE)
                .claim("tenantId", TENANT).claim("eventId", applicationId.toString())
                .issuedAt(new Date()).expiration(Date.from(Instant.now().plusSeconds(30)))
                .compact();

        assertThat(verifier().verify(unsigned)).isEmpty();
    }

    @Test
    void rs512WithTheRightKey_isRejected_onlyRs256IsApproved() throws Exception {
        String rs512 = Jwts.builder()
                .issuer("application-service").subject("application-service")
                .audience().add("document-service").and()
                .id(UUID.randomUUID().toString())
                .claim("type", "service").claim("scope", ServiceTokens.SCOPE)
                .claim("tenantId", TENANT).claim("eventId", applicationId.toString())
                .issuedAt(new Date()).expiration(Date.from(Instant.now().plusSeconds(30)))
                .signWith(APPLICATION_KEYS.getPrivate(), Jwts.SIG.RS512)
                .compact();

        assertThat(verifier().verify(rs512)).isEmpty();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "not-a-jwt", "a.b.c", "Bearer x"})
    void malformedToken_isRejectedWithoutThrowing(String token) throws Exception {
        assertThat(verifier().verify(token)).isEmpty();
    }
}
