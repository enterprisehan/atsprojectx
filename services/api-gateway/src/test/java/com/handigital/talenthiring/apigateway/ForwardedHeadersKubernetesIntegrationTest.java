package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.cloud.CloudPlatform;
import org.springframework.core.env.Environment;
import org.springframework.test.context.TestPropertySource;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The same guarantee as {@link ForwardedHeadersIntegrationTest}, as deployed in
 * a pod. There Spring Boot detects Kubernetes and, unless
 * {@code server.forward-headers-strategy} is set, installs Tomcat's
 * RemoteIpValve, which takes X-Forwarded-For from any private-range peer (this
 * loopback client included) as the client's address. application.yaml pins the
 * strategy to {@code none}, so the TCP peer stays the client.
 */
@TestPropertySource(properties = "spring.main.cloud-platform=kubernetes")
class ForwardedHeadersKubernetesIntegrationTest extends GatewayIntegrationTest {

    @Autowired
    private Environment environment;

    @Test
    void kubernetesIsDetected_andForwardHeadersAreOff() {
        assertThat(CloudPlatform.getActive(environment)).isEqualTo(CloudPlatform.KUBERNETES);
        assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualTo("none");
    }

    @ParameterizedTest
    @ValueSource(strings = {"203.0.113.9", "10.9.9.9", "203.0.113.9, 198.51.100.7", "10.0.0.5, 198.51.100.7",
            "not-an-ip", "127.0.0.2"})
    void forgedForwardedFor_fromAPrivatePeer_isReplacedByThePeerAddress(String forged) {
        send("POST", "/api/v1/auth/login", Map.of("X-Forwarded-For", forged, "X-Real-IP", "203.0.113.10",
                "Forwarded", "for=203.0.113.11"), "{}");

        assertThat(AUTH.onlyRequest().headers().get("x-forwarded-for")).containsExactly("127.0.0.1");
        assertThat(AUTH.onlyRequest().headers()).doesNotContainKey("x-real-ip");
    }

    @Test
    void twoClientsAtDifferentAddresses_areForwardedAsThemselves_whateverTheyClaim() throws Exception {
        assertThat(forwardedFor(client("127.0.0.1"), "198.51.100.1")).isEqualTo("127.0.0.1");
        assertThat(forwardedFor(client("127.0.0.2"), "198.51.100.1")).isEqualTo("127.0.0.2");
    }

    private HttpClient client(String localAddress) throws Exception {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .localAddress(InetAddress.getByName(localAddress))
                .build();
    }

    /** The X-Forwarded-For auth-service receives when {@code client} claims {@code forged}. */
    private String forwardedFor(HttpClient client, String forged) throws Exception {
        AUTH.reset();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + gatewayPort + "/api/v1/auth/login"))
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", forged)
                .build();
        client.send(request, HttpResponse.BodyHandlers.discarding());
        return String.join(",", AUTH.onlyRequest().headers().get("x-forwarded-for"));
    }
}
