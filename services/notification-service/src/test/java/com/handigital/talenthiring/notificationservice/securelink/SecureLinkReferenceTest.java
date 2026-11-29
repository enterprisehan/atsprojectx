package com.handigital.talenthiring.notificationservice.securelink;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException.Code;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** The persisted/received form of a secure link: an opaque reference only. */
class SecureLinkReferenceTest {

    static final String JWT = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJvZmZlci03ZjNjIn0.Qm9ndXNTaWduYXR1cmVGb3JUZXN0cw";

    @ParameterizedTest
    @ValueSource(strings = {"offer-7f3c9a2b", "7f3c9a2b4d1e", "a", "ABC_def-123", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void opaqueReference_isAccepted(String linkRef) {
        SecureLinkReference reference = new SecureLinkReference("offer-service", "review", linkRef);

        assertEquals(linkRef, reference.linkRef());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://careers.example.test/offers/review?token=abc", "http://x", "javascript:alert(1)",
            "data:text/html,x", "file:///etc/passwd", "careers.example.test/offers/review", "//evil.example"
    })
    void urlReference_isRejected(String linkRef) {
        assertInvalid(linkRef);
    }

    @Test
    void jwtReference_isRejected() {
        assertInvalid(JWT);
        assertInvalid("eyJhbGciOiJIUzI1NiJ9");          // a lone JWT header segment
        assertInvalid("Bearer" + "abc.def.ghi");
    }

    @ParameterizedTest
    @ValueSource(strings = {"has space", " leading", "trailing ", "tab\there", "non breaking"})
    void whitespace_isRejected(String linkRef) {
        assertInvalid(linkRef);
    }

    @ParameterizedTest
    @ValueSource(strings = {"line\nbreak", "carriage\rreturn", "header\r\nInjection: x"})
    void lineBreaks_areRejected(String linkRef) {
        assertInvalid(linkRef);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ref?x=1", "ref&jti=abc", "token=abc", "ref#fragment", "a.b", "a/b", "a%2Fb",
            "a:b", "a@b", "a+b", "pässword", ""})
    void queryFragmentAndOtherPunctuation_areRejected(String linkRef) {
        assertInvalid(linkRef);
    }

    @Test
    void overlongReference_isRejected() {
        assertInvalid("x".repeat(101));
        assertInvalid(null);
    }

    @Test
    void malformedResolverOrLinkName_isRejected() {
        assertEquals(Code.INVALID_REFERENCE, assertThrows(SecureLinkException.class,
                () -> new SecureLinkReference("Offer Service", "review", "ref")).getCode());
        assertEquals(Code.INVALID_REFERENCE, assertThrows(SecureLinkException.class,
                () -> new SecureLinkReference("offer-service", "Review-Link", "ref")).getCode());
    }

    @Test
    void errorsAndToString_neverEchoTheReference() {
        SecureLinkException failure = assertThrows(SecureLinkException.class,
                () -> new SecureLinkReference("offer-service", "review", "https://secret.example/x?token=" + JWT));

        assertFalse(failure.getMessage().contains("secret.example"));
        assertFalse(failure.getMessage().contains("eyJ"));
        assertFalse(new SecureLinkReference("offer-service", "review", "opaque-ref-1").toString().contains("opaque-ref-1"));
    }

    private static void assertInvalid(String linkRef) {
        SecureLinkException failure = assertThrows(SecureLinkException.class,
                () -> new SecureLinkReference("offer-service", "review", linkRef), String.valueOf(linkRef));
        assertEquals(Code.INVALID_REFERENCE, failure.getCode());
    }
}
