package com.handigital.talenthiring.notificationservice.securelink;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CandidateActivationUrlPolicyTest {

    private static final String TOKEN = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
    private final CandidateActivationUrlPolicy policy =
            new CandidateActivationUrlPolicy(Set.of("careers.example.test"), CandidateActivationUrlPolicy.DEFAULT_PATH);

    @Test
    void theExactActivationShape_isAccepted() {
        assertEquals(43, TOKEN.length());
        assertDoesNotThrow(() -> policy.check("https://careers.example.test/candidate/activate?token=" + TOKEN));
        assertDoesNotThrow(() -> policy.check("https://CAREERS.example.test:443/candidate/activate?token=" + TOKEN));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://careers.example.test/candidate/activate?token=" + TOKEN,
            "https://evil.example/candidate/activate?token=" + TOKEN,
            "https://careers.example.test.evil.example/candidate/activate?token=" + TOKEN,
            "https://user:pw@careers.example.test/candidate/activate?token=" + TOKEN,
            "https://careers.example.test:8443/candidate/activate?token=" + TOKEN,
            "https://careers.example.test/offers/review?token=" + TOKEN,
            "https://careers.example.test/candidate/activate/x?token=" + TOKEN,
            "https://careers.example.test/candidate/activate?token=" + TOKEN + "#frag",
            "https://careers.example.test/candidate/activate?token=" + TOKEN + "&next=https://evil.example",
            "https://careers.example.test/candidate/activate?next=x&token=" + TOKEN,
            "https://careers.example.test/candidate/activate?token=short",
            "https://careers.example.test/candidate/activate?token=" + TOKEN + "A",
            "https://careers.example.test/candidate/activate?token=BearerGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE",
            "https://careers.example.test/candidate/activate?token= bCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE",
            "javascript:alert(1)",
            ""
    })
    void anythingElse_isRejected(String url) {
        SecureLinkException failure = assertThrows(SecureLinkException.class, () -> policy.check(url));
        assertEquals(SecureLinkException.Code.RESOLVED_URL_REJECTED, failure.getCode());
        assertFalse(failure.getMessage().contains(TOKEN.substring(0, 12)), "the URL must never be echoed");
    }

    // ------------------------------------------- local http (opt-in, dev only)

    private static final String LOCAL_HTTP = "http://localhost:5173/candidate/activate?token=" + TOKEN;
    private final CandidateActivationUrlPolicy localHttp = new CandidateActivationUrlPolicy(
            Set.of("localhost", "127.0.0.1", "careers.example.test"), CandidateActivationUrlPolicy.DEFAULT_PATH, true);

    @Test
    void localHttpDisabled_byDefault_httpIsRejectedEvenForLocalhost() {
        CandidateActivationUrlPolicy standard = new CandidateActivationUrlPolicy(
                Set.of("localhost"), CandidateActivationUrlPolicy.DEFAULT_PATH);
        CandidateActivationUrlPolicy explicitlyOff = new CandidateActivationUrlPolicy(
                Set.of("localhost"), CandidateActivationUrlPolicy.DEFAULT_PATH, false);
        for (CandidateActivationUrlPolicy policy : java.util.List.of(standard, explicitlyOff)) {
            assertFalse(policy.allowsLocalHttp());
            SecureLinkException failure = assertThrows(SecureLinkException.class, () -> policy.check(LOCAL_HTTP));
            assertTrue(failure.getMessage().contains("scheme must be https"));
            assertFalse(failure.getMessage().contains(TOKEN.substring(0, 12)), "the URL must never be echoed");
            // https on localhost still works exactly as before.
            assertDoesNotThrow(() -> policy.check("https://localhost/candidate/activate?token=" + TOKEN));
        }
    }

    @Test
    void localHttpEnabled_acceptsTheListedLoopbackHosts_onAnyPort() {
        assertTrue(localHttp.allowsLocalHttp());
        assertDoesNotThrow(() -> localHttp.check(LOCAL_HTTP));
        assertDoesNotThrow(() -> localHttp.check("http://LOCALHOST:5173/candidate/activate?token=" + TOKEN));
        assertDoesNotThrow(() -> localHttp.check("http://127.0.0.1:5173/candidate/activate?token=" + TOKEN));
        assertDoesNotThrow(() -> localHttp.check("http://localhost/candidate/activate?token=" + TOKEN));
    }

    @Test
    void localHttpEnabled_leavesHttpsBehaviourUnchanged() {
        assertDoesNotThrow(() -> localHttp.check("https://careers.example.test/candidate/activate?token=" + TOKEN));
        assertDoesNotThrow(() -> localHttp.check("https://localhost/candidate/activate?token=" + TOKEN));
        // https keeps its port rule.
        assertThrows(SecureLinkException.class,
                () -> localHttp.check("https://careers.example.test:8443/candidate/activate?token=" + TOKEN));
    }

    @Test
    void localHttpEnabled_butLoopbackNotListed_isRejected_andNotReportedAsAllowed() {
        CandidateActivationUrlPolicy notListed = new CandidateActivationUrlPolicy(
                Set.of("careers.example.test"), CandidateActivationUrlPolicy.DEFAULT_PATH, true);
        assertFalse(notListed.allowsLocalHttp());
        assertThrows(SecureLinkException.class, () -> notListed.check(LOCAL_HTTP));
        assertThrows(SecureLinkException.class,
                () -> notListed.check("http://127.0.0.1:5173/candidate/activate?token=" + TOKEN));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // http to a listed but non-loopback host stays refused.
            "http://careers.example.test/candidate/activate?token=" + TOKEN,
            // Hosts that merely look local.
            "http://localhost.evil.example:5173/candidate/activate?token=" + TOKEN,
            "http://evil.example:5173/candidate/activate?token=" + TOKEN,
            "http://0.0.0.0:5173/candidate/activate?token=" + TOKEN,
            "http://[::1]:5173/candidate/activate?token=" + TOKEN,
            // Every non-scheme rule still applies to local http.
            "http://user:pw@localhost:5173/candidate/activate?token=" + TOKEN,
            "http://localhost:5173/offers/review?token=" + TOKEN,
            "http://localhost:5173/candidate/activate/x?token=" + TOKEN,
            "http://localhost:5173/candidate/activate?token=" + TOKEN + "#frag",
            "http://localhost:5173/candidate/activate?token=" + TOKEN + "&next=http://evil.example",
            "http://localhost:5173/candidate/activate?token=short",
            "http://localhost:5173/candidate/activate?token=BearerGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE",
            // Other schemes are still refused.
            "ftp://localhost:5173/candidate/activate?token=" + TOKEN,
            "javascript:alert(1)"
    })
    void localHttpEnabled_everythingElse_isStillRejected(String url) {
        SecureLinkException failure = assertThrows(SecureLinkException.class, () -> localHttp.check(url));
        assertEquals(SecureLinkException.Code.RESOLVED_URL_REJECTED, failure.getCode());
        assertFalse(failure.getMessage().contains(TOKEN.substring(0, 12)), "the URL must never be echoed");
    }

    @Test
    void noApprovedHost_rejectsEverything() {
        CandidateActivationUrlPolicy closed = new CandidateActivationUrlPolicy(Set.of(), CandidateActivationUrlPolicy.DEFAULT_PATH);
        assertThrows(SecureLinkException.class,
                () -> closed.check("https://careers.example.test/candidate/activate?token=" + TOKEN));
    }
}
