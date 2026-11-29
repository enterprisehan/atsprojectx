package com.handigital.talenthiring.authservice.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;

class TrustedProxiesTest {

    // ------------------------------------------------------------ matching

    @Test
    void exactAddress_matchesOnlyThatAddress() {
        TrustedProxies proxies = new TrustedProxies("10.213.80.10");

        assertTrue(proxies.isTrusted("10.213.80.10"));
        assertFalse(proxies.isTrusted("10.213.80.11"));
        assertFalse(proxies.isTrusted("10.213.80.1"));
    }

    @Test
    void ipv4Cidr_matchesInsideAndRejectsOutside() {
        TrustedProxies proxies = new TrustedProxies("10.244.0.0/16");

        assertTrue(proxies.isTrusted("10.244.0.0"));
        assertTrue(proxies.isTrusted("10.244.255.255"));
        assertTrue(proxies.isTrusted("10.244.17.3"));
        assertFalse(proxies.isTrusted("10.245.0.0"));
        assertFalse(proxies.isTrusted("10.243.255.255"));
    }

    @Test
    void ipv4Cidr_withPrefixNotOnAByteBoundary() {
        TrustedProxies proxies = new TrustedProxies("192.168.1.64/26");

        assertTrue(proxies.isTrusted("192.168.1.64"));
        assertTrue(proxies.isTrusted("192.168.1.127"));
        assertFalse(proxies.isTrusted("192.168.1.63"));
        assertFalse(proxies.isTrusted("192.168.1.128"));
    }

    @Test
    void ipv6ExactAndCidr() {
        TrustedProxies proxies = new TrustedProxies("fd00:10:244::/56, 2001:db8::7");

        assertTrue(proxies.isTrusted("fd00:10:244::1"));
        assertTrue(proxies.isTrusted("fd00:10:244:ff:ffff:ffff:ffff:ffff"));
        assertFalse(proxies.isTrusted("fd00:10:244:100::1"));
        assertTrue(proxies.isTrusted("2001:db8::7"));
        assertTrue(proxies.isTrusted("2001:0db8:0:0:0:0:0:7"), "the same address in another notation");
        assertFalse(proxies.isTrusted("2001:db8::8"));
    }

    @Test
    void defaultLoopbackList_matchesBothIpv6Notations() {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1,0:0:0:0:0:0:0:1");

        assertTrue(proxies.isTrusted("127.0.0.1"));
        assertTrue(proxies.isTrusted("0:0:0:0:0:0:0:1"));
        assertTrue(proxies.isTrusted("::1"));
        assertFalse(proxies.isTrusted("127.0.0.2"));
    }

    @Test
    void ipv4AndIpv6RangesNeverMatchTheOtherFamily() {
        assertFalse(new TrustedProxies("10.0.0.0/8").isTrusted("fd00::1"));
        assertFalse(new TrustedProxies("fd00::/8").isTrusted("10.0.0.1"));
    }

    @Test
    void ipv4MappedIpv6Peer_matchesItsIpv4Range() {
        assertTrue(new TrustedProxies("10.213.80.10").isTrusted("::ffff:10.213.80.10"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "localhost", "gateway.example.com", "10.213.80.10/32", "999.1.1.1",
            "fe80::1%eth0", "[::1]", ".::1", "unknown"})
    void nonLiteralsAreNeverTrusted(String peer) {
        TrustedProxies proxies = new TrustedProxies("10.213.80.10,::1");

        assertFalse(proxies.isTrusted(peer));
    }

    @Test
    void nullPeer_isNotTrusted() {
        assertFalse(new TrustedProxies("127.0.0.1").isTrusted(null));
    }

    @Test
    void emptyList_trustsNothing() {
        TrustedProxies proxies = new TrustedProxies(" , ");

        assertFalse(proxies.isTrusted("127.0.0.1"));
    }

    @Test
    void duplicateEntries_areAccepted() {
        assertTrue(new TrustedProxies("127.0.0.1,127.0.0.1").isTrusted("127.0.0.1"));
    }

    // ------------------------------------------------------------ validation

    @ParameterizedTest
    @ValueSource(strings = {
            "gateway",                 // host name: never resolved
            "10.213.80",               // incomplete
            "10.213.80.10/33",         // prefix too long for IPv4
            "fd00::/129",              // prefix too long for IPv6
            "10.0.0.0/",               // missing prefix
            "10.0.0.0/-1",
            "10.0.0.0/abc",
            "10.213.80.10/24",         // host bits set: ambiguous
            "fd00::1/64",
            "0.0.0.0/0",               // would trust every peer
            "::/0",
            "fe80::1%eth0",            // zone IDs are not accepted
    })
    void invalidEntry_failsAtStartup(String entry) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> new TrustedProxies("127.0.0.1," + entry));

        assertTrue(error.getMessage().contains(entry.strip()), error.getMessage());
    }

    // ------------------------------------------------------------ resolveClientIp

    @Test
    void untrustedPeer_spoofedHeadersAreIgnored() {
        TrustedProxies proxies = new TrustedProxies("10.244.0.0/16");
        MockHttpServletRequest request = request("203.0.113.5");
        request.addHeader("X-Forwarded-For", "1.1.1.1");
        request.addHeader("X-Real-IP", "2.2.2.2");

        assertEquals("203.0.113.5", proxies.resolveClientIp(request));
    }

    @Test
    void trustedPeer_usesFirstForwardedForEntry() {
        TrustedProxies proxies = new TrustedProxies("10.244.0.0/16");
        MockHttpServletRequest request = request("10.244.3.4");
        request.addHeader("X-Forwarded-For", " 198.51.100.7 , 10.244.9.9");

        assertEquals("198.51.100.7", proxies.resolveClientIp(request));
    }

    @Test
    void trustedPeer_forwardedIpv6Client() {
        TrustedProxies proxies = new TrustedProxies("10.213.80.10");
        MockHttpServletRequest request = request("10.213.80.10");
        request.addHeader("X-Forwarded-For", "2001:db8::42");

        assertEquals("2001:db8::42", proxies.resolveClientIp(request));
    }

    @Test
    void trustedPeer_fallsBackToRealIpWithoutForwardedFor() {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Real-IP", "198.51.100.8");

        assertEquals("198.51.100.8", proxies.resolveClientIp(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-an-ip", "198.51.100.7:4444", "evil.example.com", "999.0.0.1"})
    void trustedPeer_invalidForwardedValue_fallsBackToThePeer(String forwarded) {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Forwarded-For", forwarded);
        request.addHeader("X-Real-IP", "198.51.100.9");

        assertEquals("127.0.0.1", proxies.resolveClientIp(request),
                "an unusable X-Forwarded-For must not be replaced by another header's value");
    }

    // The API gateway forwards getRemoteAddr(): a bare address, never a port or brackets.
    @ParameterizedTest
    @ValueSource(strings = {"198.51.100.7:4444", "198.51.100.7:", "1.2.3.4:80:90", "[198.51.100.7]:80",
            "[2001:db8::42]:8443", "[2001:db8::42]", "[::1]:80", "[::1]"})
    void trustedPeer_forwardedAddressWithPortOrBrackets_fallsBackToThePeer(String forwarded) {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Forwarded-For", forwarded);
        request.addHeader("X-Real-IP", "198.51.100.9");

        assertEquals("127.0.0.1", proxies.resolveClientIp(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {"198.51.100.8:80", "[2001:db8::8]:443", "[2001:db8::8]", "localhost", "2001:db8:::8"})
    void trustedPeer_unusableRealIp_fallsBackToThePeer(String realIp) {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Real-IP", realIp);

        assertEquals("127.0.0.1", proxies.resolveClientIp(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {"::1", "2001:db8::42", "2001:0db8:0:0:0:0:0:42", "::ffff:198.51.100.7",
            "2001:db8::1:8080"})
    void trustedPeer_bareIpv6Forwarded_isUsedAsIs(String forwarded) {
        // A bare IPv6 is never split into address and port: 2001:db8::1:8080 is itself an address.
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Forwarded-For", forwarded);

        assertEquals(forwarded, proxies.resolveClientIp(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {",", " , 198.51.100.7", "198.51.100.7 198.51.100.8", "\"198.51.100.7\"",
            "for=198.51.100.7", "2001:db8:::1", "2001:db8::42%eth0", "::ffff:999.1.1.1", "1.2.3.4.5",
            "0x7f.0.0.1", "127.1", "localhost", "unknown", "_gateway", "1.2.3.4/32",
            "::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::::"})
    void trustedPeer_malformedForwardedFor_fallsBackToThePeer(String forwarded) {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Forwarded-For", forwarded);
        request.addHeader("X-Real-IP", "198.51.100.9");

        assertEquals("127.0.0.1", proxies.resolveClientIp(request),
                "a malformed X-Forwarded-For is never replaced by X-Real-IP or resolved by DNS");
    }

    @Test
    void trustedPeer_blankForwardedFor_isTreatedAsAbsent() {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request("127.0.0.1");
        request.addHeader("X-Forwarded-For", "   ");
        request.addHeader("X-Real-IP", "198.51.100.9");

        assertEquals("198.51.100.9", proxies.resolveClientIp(request));
    }

    @Test
    void trustedPeer_withoutHeaders_isItself() {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");

        assertEquals("127.0.0.1", proxies.resolveClientIp(request("127.0.0.1")));
    }

    @Test
    void missingPeer_isUnknown() {
        TrustedProxies proxies = new TrustedProxies("127.0.0.1");
        MockHttpServletRequest request = request(null);
        request.addHeader("X-Forwarded-For", "198.51.100.7");

        assertEquals(TrustedProxies.UNKNOWN, proxies.resolveClientIp(request));
    }

    private static MockHttpServletRequest request(String peer) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr(peer);
        return request;
    }
}
