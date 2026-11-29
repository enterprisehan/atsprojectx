package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static com.handigital.talenthiring.notificationservice.securelink.SecureLinkReferenceTest.JWT;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The transient Offer review URL — the one place a signed token is allowed —
 * exactly as offer-service's PublicOfferService builds it:
 * {frontend base}/offers/review?token={JWT}.
 */
class OfferReviewUrlPolicyTest {

    private static final String HOST = "careers.example.test";
    private static final String VALID = "https://" + HOST + "/offers/review?token=" + JWT;

    private final OfferReviewUrlPolicy policy = new OfferReviewUrlPolicy(Set.of(HOST, "Portal.Example.Test"),
            OfferReviewUrlPolicy.DEFAULT_PATH);

    @Test
    void theKnownOfferReviewShape_isAccepted_signedTokenIncluded() {
        assertDoesNotThrow(() -> policy.check(VALID));
        assertDoesNotThrow(() -> policy.check("https://CAREERS.example.test/offers/review?token=" + JWT));
        assertDoesNotThrow(() -> policy.check("https://portal.example.test:443/offers/review?token=" + JWT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://", "HTTPS://", "ftp://", "wss://"})
    void nonHttpsScheme_isRejected(String scheme) {
        assertRejected(scheme + HOST + "/offers/review?token=" + JWT, "scheme");
    }

    @ParameterizedTest
    @ValueSource(strings = {"javascript:alert(document.cookie)", "data:text/html;base64,PHNjcmlwdD4=",
            "file:///etc/passwd", "vbscript:msgbox(1)", "mailto:x@example.com"})
    void dangerousSchemes_areRejected(String url) {
        assertRejected(url, "");
    }

    @ParameterizedTest
    @ValueSource(strings = {"evil.example", "careers.example.test.evil.example", "evil-careers.example.test",
            "example.test", "localhost", "127.0.0.1"})
    void unexpectedHost_isRejected(String host) {
        assertRejected("https://" + host + "/offers/review?token=" + JWT, "host is not approved");
    }

    @Test
    void credentialsOrPortInTheAuthority_areRejected() {
        assertRejected("https://user:pass@" + HOST + "/offers/review?token=" + JWT, "credentials in authority");
        assertRejected("https://" + HOST + ":8443/offers/review?token=" + JWT, "port");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/offers/review/", "/offers/reviewx", "/offers", "/x/offers/review", "/offers/%72eview",
            "/offers/../offers/review", "/admin"})
    void unexpectedPath_isRejected(String path) {
        assertRejected("https://" + HOST + path + "?token=" + JWT, "");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?", "?token=", "?token=not-a-jwt", "?token=" + JWT + "&jti=abc",
            "?token=" + JWT + "&token=" + JWT, "?access_token=" + JWT, "?redirect=https://evil.example",
            "?token=" + JWT + "#frag", "?token=a.b"})
    void anyQueryButTheSingleSignedToken_isRejected(String query) {
        assertRejected("https://" + HOST + "/offers/review" + query, "");
    }

    @Test
    void bearerAuthorizationAndControlCharacters_areRejected() {
        assertRejected(VALID.replace("token=", "token=Bearer"), "");
        assertRejected("https://" + HOST + "/offers/review?Authorization=" + JWT, "credential material");
        assertRejected(VALID + "\r\nBcc: x@example.com", "whitespace or control character");
        assertRejected(VALID.replace("/offers", " /offers"), "whitespace or control character");
        assertRejected("https://" + HOST + "\\@evil.example/offers/review?token=" + JWT, "");
    }

    @Test
    void emptyAllowlist_refusesEverything_failClosed() {
        OfferReviewUrlPolicy closed = new OfferReviewUrlPolicy(Set.of(), OfferReviewUrlPolicy.DEFAULT_PATH);

        assertEquals(Code.RESOLVED_URL_REJECTED, assertThrows(SecureLinkException.class, () -> closed.check(VALID)).getCode());
    }

    @Test
    void invalidConfiguration_failsFast() {
        assertThrows(IllegalStateException.class, () -> new OfferReviewUrlPolicy(Set.of("https://x.example"), "/offers/review"));
        assertThrows(IllegalStateException.class, () -> new OfferReviewUrlPolicy(Set.of(HOST), "offers/review"));
        assertThrows(IllegalStateException.class, () -> new OfferReviewUrlPolicy(Set.of(HOST), "/offers/review?x=1"));
    }

    @Test
    void rejectionMessages_neverContainTheUrlOrToken() {
        SecureLinkException failure = assertThrows(SecureLinkException.class,
                () -> policy.check("https://evil.example/offers/review?token=" + JWT));

        assertFalse(failure.getMessage().contains("evil.example"));
        assertFalse(failure.getMessage().contains("eyJ"));
    }

    private void assertRejected(String url, String reason) {
        SecureLinkException failure = assertThrows(SecureLinkException.class, () -> policy.check(url), url);
        assertEquals(Code.RESOLVED_URL_REJECTED, failure.getCode());
        assertTrue(failure.getMessage().contains(reason), failure.getMessage());
    }
}
