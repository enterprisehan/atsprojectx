package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream.RecordedRequest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway is the edge, so its TCP peer is the client. Services get that
 * address â€” and only that address â€” in X-Forwarded-For, so their rate limiting
 * and login records see the real client, and a client cannot spoof it. Every
 * other client-supplied forwarding header is dropped.
 */
class ForwardedHeadersIntegrationTest extends GatewayIntegrationTest {

    @Test
    void forwardsThePeerAddressAndDropsEverythingTheClientClaimed() {
        send("POST", "/api/v1/auth/login", Map.of(
                "X-Forwarded-For", "203.0.113.9",
                "X-Forwarded-Host", "evil.example",
                "X-Forwarded-Proto", "https",
                "X-Forwarded-Port", "443",
                "Forwarded", "for=203.0.113.9;proto=https"), "{}");

        RecordedRequest received = AUTH.onlyRequest();
        // The test client connects over loopback; that peer address is all that is forwarded.
        assertThat(received.headers().get("x-forwarded-for")).containsExactly("127.0.0.1");
        assertThat(received.headers().keySet())
                .filteredOn(name -> name.startsWith("x-forwarded-"))
                .containsExactly("x-forwarded-for");
        assertThat(received.headers()).doesNotContainKey("forwarded");
        assertThat(received.headers().toString()).doesNotContain("203.0.113.9", "evil.example");
    }

    @Test
    void forwardsThePeerAddressWhenTheClientSentNone() {
        send("GET", "/api/v1/jobs");

        assertThat(JOB.onlyRequest().headers().get("x-forwarded-for")).containsExactly("127.0.0.1");
    }

    @Test
    void clientSuppliedRealIpIsNeverForwarded() {
        send("POST", "/api/v1/auth/login", Map.of("X-Real-IP", "203.0.113.10"), "{}");
        send("GET", "/api/v1/careers/jobs", Map.of("X-Real-IP", "203.0.113.11"), null);

        assertThat(AUTH.onlyRequest().headers()).doesNotContainKey("x-real-ip");
        assertThat(AUTH.onlyRequest().headers().get("x-forwarded-for")).containsExactly("127.0.0.1");
        assertThat(LEGACY.onlyRequest().headers()).doesNotContainKey("x-real-ip");
    }

    @Test
    void legacyBackendAlsoReceivesOnlyThePeerAddress() {
        send("GET", "/api/v1/careers/jobs", Map.of("X-Forwarded-For", "198.51.100.7, 10.0.0.1"), null);

        assertThat(LEGACY.onlyRequest().headers().get("x-forwarded-for")).containsExactly("127.0.0.1");
    }

    @Test
    void generatesCorrelationIdWhenClientSentNone() {
        send("GET", "/api/v1/jobs");

        assertThat(JOB.onlyRequest().headers().get("x-correlation-id")).isNotNull().isNotEmpty();
    }

    @Test
    void clientSuppliedInternalServiceHeadersAreStripped() {
        send("GET", "/api/v1/jobs", Map.of(
                "X-Internal-Service-Key", "forged-secret",
                "X-Source-Service", "forged-service"), null);

        assertThat(JOB.onlyRequest().headers()).doesNotContainKey("x-internal-service-key");
        assertThat(JOB.onlyRequest().headers()).doesNotContainKey("x-source-service");
    }

    @Test
    void preservesClientSuppliedCorrelationId() {
        send("GET", "/api/v1/jobs", Map.of("X-Correlation-Id", "trace-xyz-123"), null);

        assertThat(JOB.onlyRequest().headers().get("x-correlation-id")).containsExactly("trace-xyz-123");
    }
}
