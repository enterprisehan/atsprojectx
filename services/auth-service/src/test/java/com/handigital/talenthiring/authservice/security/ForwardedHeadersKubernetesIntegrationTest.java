package com.handigital.talenthiring.authservice.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cloud.CloudPlatform;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.TestPropertySource;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Rate limiting as deployed in a pod, over a real socket. There Spring Boot
 * detects Kubernetes and, unless {@code server.forward-headers-strategy} is set,
 * installs Tomcat's RemoteIpValve: it would replace the remote address with
 * X-Forwarded-For from any private-range peer before {@link TrustedProxies}
 * sees it, letting any pod pick a fresh bucket per attempt. application.yaml
 * pins the strategy to {@code none}, so only TrustedProxies reads those headers.
 *
 * <p>127.0.0.1 is the trusted proxy (the gateway); 127.0.0.2 stands in for any
 * other in-cluster caller.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "spring.main.cloud-platform=kubernetes",
        "auth.rate-limit.limit=1",
        "auth.rate-limit.trusted-proxies=127.0.0.1",
        "auth.notification-outbox.relay.enabled=false"})
class ForwardedHeadersKubernetesIntegrationTest {

    private static final String TRUSTED_PROXY = "127.0.0.1";
    private static final String UNTRUSTED_PEER = "127.0.0.2";

    @LocalServerPort
    private int port;

    @Autowired
    private Environment environment;

    @Test
    void kubernetesIsDetected_andForwardHeadersAreOff() {
        assertEquals(CloudPlatform.KUBERNETES, CloudPlatform.getActive(environment));
        assertEquals("none", environment.getProperty("server.forward-headers-strategy"));
    }

    @Test
    void untrustedPeer_cannotChooseItsRateLimitKey_withForgedHeaders() throws Exception {
        assertEquals(401, login(UNTRUSTED_PEER, Map.of("X-Forwarded-For", "198.51.100.1")),
                "the first attempt reaches the login handler");
        assertEquals(429, login(UNTRUSTED_PEER, Map.of("X-Forwarded-For", "198.51.100.2")),
                "a different forged X-Forwarded-For is still the same client");
        assertEquals(429, login(UNTRUSTED_PEER, Map.of("X-Forwarded-For", "10.0.0.5, 198.51.100.3")));
        assertEquals(429, login(UNTRUSTED_PEER, Map.of("X-Forwarded-For", TRUSTED_PROXY, "X-Real-IP", "198.51.100.4")),
                "claiming to be the trusted proxy changes nothing");
        assertEquals(429, login(UNTRUSTED_PEER, Map.of()),
                "every attempt was counted against the peer's real address");
    }

    @Test
    void trustedProxy_forwardedClientsStillHaveTheirOwnBuckets() throws Exception {
        assertEquals(401, login(TRUSTED_PROXY, Map.of("X-Forwarded-For", "203.0.113.21")));
        assertEquals(401, login(TRUSTED_PROXY, Map.of("X-Forwarded-For", "203.0.113.22")),
                "a second client behind the gateway has its own bucket");
        assertEquals(429, login(TRUSTED_PROXY, Map.of("X-Forwarded-For", "203.0.113.21")),
                "the first client is limited by its forwarded address");
    }

    /** POSTs a failing login from {@code peer} and returns the status. */
    private int login(String peer, Map<String, String> headers) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .localAddress(InetAddress.getByName(peer))
                .build();
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"forwarded_probe\",\"password\":\"x\"}"))
                .header("Content-Type", "application/json");
        headers.forEach(request::header);
        return client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
