package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.config.JwtConfig;
import com.handigital.talenthiring.authservice.config.JwtKeyRing;
import com.handigital.talenthiring.authservice.exception.AuthException;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Stage A1 rotation readiness: tokens name their signing key ({@code kid}), and a
 * retired key listed in AUTH_JWT_PREVIOUS_PUBLIC_KEYS keeps its tokens valid for the
 * rotation window — without changing the signature algorithm downstream verifiers see.
 */
class JwtKeyRotationTest {

    private static final KeyPair OLD = rsa(2048);
    private static final KeyPair NEW = rsa(2048);

    private static KeyPair rsa(int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(bits);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static JwtService service(KeyPair signing, PublicKey... previous) {
        return new JwtService(JwtKeyRing.of(signing.getPrivate(), signing.getPublic(), List.of(previous)), 60, 7, 1440);
    }

    private static String pem(KeyPair pair) {
        return "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(pair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
    }

    private static String header(String token) {
        return new String(Base64.getUrlDecoder().decode(token.substring(0, token.indexOf('.'))), StandardCharsets.UTF_8);
    }

    private static String legacyToken(KeyPair signer) {
        return Jwts.builder().subject("7").claim("type", "access")
                .issuedAt(new Date()).expiration(Date.from(Instant.now().plusSeconds(300)))
                .signWith(signer.getPrivate()).compact();
    }

    @Test
    void everyIssuedTokenNamesItsSigningKey() {
        JwtService jwt = service(NEW);
        String kid = JwtKeyRing.keyId(NEW.getPublic());

        assertThat(kid).matches("rsa-[0-9a-f]{16}");
        assertThat(header(jwt.generateAccessToken(1, "u", "STAFF", "t", Set.of()))).contains("\"kid\":\"" + kid + "\"");
        assertThat(header(jwt.generateRefreshToken(1, "t"))).contains("\"kid\":\"" + kid + "\"");
        assertThat(header(jwt.generateVerificationToken(1))).contains("\"kid\":\"" + kid + "\"");
    }

    @Test
    void theSignatureAlgorithmIsUnchangedForDownstreamVerifiers() {
        // jjwt picks the algorithm from the key size, exactly as before key ids were added.
        assertThat(header(service(NEW).generateAccessToken(1, "u", "STAFF", "t"))).contains("\"alg\":\"RS256\"");
        KeyPair large = rsa(4096);
        assertThat(header(service(large).generateAccessToken(1, "u", "STAFF", "t")))
                .contains("\"alg\":\"" + header(legacyToken(large)).replaceAll(".*\"alg\":\"([A-Z0-9]+)\".*", "$1") + "\"");
    }

    @Test
    void aTokenFromTheRetiredKeyVerifiesDuringTheRotationWindowOnly() {
        String issuedBeforeRotation = service(OLD).generateRefreshToken(42, "tenant-a");

        assertThat(service(NEW, OLD.getPublic()).validateToken(issuedBeforeRotation, "refresh").getSubject()).isEqualTo("42");
        assertThatThrownBy(() -> service(NEW).validateToken(issuedBeforeRotation))
                .isInstanceOf(AuthException.class)
                .extracting("errorCode").isEqualTo("TOKEN_INVALID");
    }

    @Test
    void newTokensVerifyWithTheNewKeyAndOldTokensKeepTheirExpiry() throws Exception {
        JwtService rotated = service(NEW, OLD.getPublic());
        assertThat(rotated.validateToken(rotated.generateAccessToken(1, "u", "STAFF", "t"), "access")).isNotNull();

        JwtService oldShortLived = new JwtService(OLD.getPrivate(), OLD.getPublic(), 0, 0, 0);
        String expired = oldShortLived.generateAccessToken(1, "u", "STAFF", "t");
        Thread.sleep(1100);
        assertThatThrownBy(() -> rotated.validateToken(expired))
                .isInstanceOf(AuthException.class)
                .extracting("errorCode").isEqualTo("TOKEN_EXPIRED");
    }

    @Test
    void anUnknownKeyIdIsRejected() {
        String token = service(rsa(2048)).generateAccessToken(1, "u", "STAFF", "t");
        assertThatThrownBy(() -> service(NEW, OLD.getPublic()).validateToken(token))
                .isInstanceOf(AuthException.class)
                .extracting("errorCode").isEqualTo("TOKEN_INVALID");
    }

    @Test
    void aKeyIdCannotRedirectVerificationToAnotherKey() {
        // Signed by NEW but claiming OLD's kid: verified with OLD's key, so it fails.
        String forged = Jwts.builder().header().keyId(JwtKeyRing.keyId(OLD.getPublic())).and()
                .subject("1").claim("type", "access").expiration(Date.from(Instant.now().plusSeconds(60)))
                .signWith(NEW.getPrivate()).compact();
        assertThatThrownBy(() -> service(NEW, OLD.getPublic()).validateToken(forged))
                .isInstanceOf(AuthException.class)
                .extracting("errorCode").isEqualTo("TOKEN_INVALID");
    }

    @Test
    void tokensIssuedBeforeKeyIdsExistedStillVerify() {
        assertThat(service(NEW).validateToken(legacyToken(NEW)).getSubject()).isEqualTo("7");
        assertThat(service(NEW, OLD.getPublic()).validateToken(legacyToken(OLD)).getSubject()).isEqualTo("7");
        assertThatThrownBy(() -> service(NEW, OLD.getPublic()).validateToken(legacyToken(rsa(2048))))
                .isInstanceOf(AuthException.class)
                .extracting("errorCode").isEqualTo("TOKEN_INVALID");
    }

    @Test
    void previousKeysAreLoadedAndValidatedFromConfiguration(@TempDir Path dir) throws Exception {
        KeyPair older = rsa(2048);
        Path olderFile = Files.writeString(dir.resolve("older.pem"), pem(older));
        String newPrivate = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(NEW.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
        MockEnvironment staging = new MockEnvironment();
        staging.setActiveProfiles("staging");

        JwtConfig config = new JwtConfig(newPrivate, "", pem(OLD) + "," + olderFile, staging);
        JwtKeyRing ring = config.jwtKeyRing(config.jwtPrivateKey(), config.jwtPublicKey());
        assertThat(ring.verificationKeyIds()).containsExactly(
                JwtKeyRing.keyId(NEW.getPublic()), JwtKeyRing.keyId(OLD.getPublic()), JwtKeyRing.keyId(older.getPublic()));

        JwtConfig broken = new JwtConfig(newPrivate, "", pem(OLD) + ",/no/such/key.pem", staging);
        assertThatThrownBy(() -> broken.jwtKeyRing(broken.jwtPrivateKey(), broken.jwtPublicKey()))
                .hasMessageContaining("AUTH_JWT_PREVIOUS_PUBLIC_KEYS[2]");

        String committed = new String(new org.springframework.core.io.ClassPathResource("keys/public_key.pem")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        JwtConfig exposed = new JwtConfig(newPrivate, "", committed, staging);
        assertThatThrownBy(() -> exposed.jwtKeyRing(exposed.jwtPrivateKey(), exposed.jwtPublicKey()))
                .hasMessageContaining("AUTH_JWT_PREVIOUS_PUBLIC_KEYS[1] is the committed");
    }
}
