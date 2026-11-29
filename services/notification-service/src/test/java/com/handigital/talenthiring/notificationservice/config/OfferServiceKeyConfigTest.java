package com.handigital.talenthiring.notificationservice.config;

import com.handigital.talenthiring.notificationservice.config.OfferServiceKeyConfig.OfferServiceVerificationKey;
import com.handigital.talenthiring.notificationservice.security.ServiceTokenVerifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.publicKeyPem;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The configured Offer Service public key is the one actually used, and an
 * unconfigured key means no key at all — there is no bundled fallback.
 */
class OfferServiceKeyConfigTest {

    private static final KeyPair OFFER_KEYS = rsa(2048);
    private static final KeyPair OTHER_KEYS = rsa(2048);

    private final OfferServiceKeyConfig config = new OfferServiceKeyConfig();

    @Test
    void inlinePem_isTheKeyTheVerifierUses() throws Exception {
        OfferServiceVerificationKey key = config.offerServiceVerificationKey(publicKeyPem(OFFER_KEYS));
        ServiceTokenVerifier verifier = new ServiceTokenVerifier(key);

        assertEquals(OFFER_KEYS.getPublic(), key.key());
        assertTrue(verifier.verify(sign(validClaims(UUID.randomUUID()), OFFER_KEYS.getPrivate())).isPresent());
        assertFalse(verifier.verify(sign(validClaims(UUID.randomUUID()), OTHER_KEYS.getPrivate())).isPresent());
    }

    @Test
    void filePath_isRead(@TempDir Path directory) throws Exception {
        Path file = Files.writeString(directory.resolve("offer_service_public_key.pem"), publicKeyPem(OFFER_KEYS));

        assertEquals(OFFER_KEYS.getPublic(), config.offerServiceVerificationKey(file.toString()).key());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void emptyConfiguration_meansNoKey_andNoFallback(String configured) throws Exception {
        assertNull(config.offerServiceVerificationKey(configured).key());
        assertNull(config.offerServiceVerificationKey(null).key());
    }

    @Test
    void missingKeyFile_failsStartup() {
        assertThrows(IllegalStateException.class,
                () -> config.offerServiceVerificationKey("/definitely/not/here/offer_service_public_key.pem"));
    }

    @Test
    void noPublicKeyIsBundledOnTheClasspath() {
        assertNull(getClass().getClassLoader().getResource("keys/offer_service_public_key.pem"));
        assertNull(getClass().getClassLoader().getResource("keys/public_key.pem"));
    }
}
