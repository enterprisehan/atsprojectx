package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.TestIsolation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A service that refuses connections: every upstream URL points at a closed
 * port. The gateway answers 502 UPSTREAM_UNAVAILABLE in its own error shape and
 * leaks nothing about the upstream.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class UnavailableUpstreamIntegrationTest {

    private static final ServerSocket RESERVED_SOCKET = openSocket();
    private static final int CLOSED_PORT = RESERVED_SOCKET.getLocalPort();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int gatewayPort;

    @BeforeAll
    static void releaseReservedPort() throws IOException {
        if (RESERVED_SOCKET != null && !RESERVED_SOCKET.isClosed()) {
            RESERVED_SOCKET.close();
        }
    }

    @AfterAll
    static void cleanUpReservedPort() throws IOException {
        if (RESERVED_SOCKET != null && !RESERVED_SOCKET.isClosed()) {
            RESERVED_SOCKET.close();
        }
    }

    @DynamicPropertySource
    static void upstreamsDown(DynamicPropertyRegistry registry) {
        registry.add(TestIsolation.DOWNSTREAM_STUBS_PROPERTY, () -> "true");
        for (String service : new String[] {"auth", "job", "candidate", "application", "document", "interview", "offer", "ai", "audit", "legacy"}) {
            registry.add("gateway.services." + service, () -> "http://127.0.0.1:" + CLOSED_PORT);
        }
    }

    @Test
    void refusedConnectionIsA502InTheGatewayErrorShape() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/api/v1/jobs?size=5")).GET());

        assertUpstreamUnavailable(response, "/api/v1/jobs");
    }

    @Test
    void refusedConnectionWithARequestBodyIsAlsoA502() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/api/v1/applications/5d2a/status"))
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"action\":\"screening.select\"}")));

        assertUpstreamUnavailable(response, "/api/v1/applications/5d2a/status");
    }

    /** The mapping applies only to proxied routes; the gateway's own 404s are unchanged. */
    @Test
    void unmigratedPathIsStillANotFound() throws Exception {
        HttpResponse<String> response = send(HttpRequest.newBuilder(uri("/api/v1/settings")).GET());

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(JSON.readTree(response.body()).get("error").asString()).isEqualTo("ENDPOINT_NOT_MIGRATED");
    }

    private void assertUpstreamUnavailable(HttpResponse<String> response, String path) {
        assertThat(response.statusCode()).isEqualTo(502);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                contentType -> assertThat(contentType).startsWith("application/json"));
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("status").asInt()).isEqualTo(502);
        assertThat(body.get("error").asString()).isEqualTo("UPSTREAM_UNAVAILABLE");
        assertThat(body.get("message").asString()).isEqualTo("The service is unavailable. Please try again later.");
        assertThat(body.get("path").asString()).isEqualTo(path);
        assertThat(body.get("timestamp").asString()).isNotBlank();
        assertThat(body.get("details").isArray()).isTrue();
        assertThat(body.get("details").size()).isZero();
        assertThat(response.body()).doesNotContain(
                String.valueOf(CLOSED_PORT), "localhost", "127.0.0.1", "Connection refused",
                "ConnectException", "ResourceAccessException", "java.", "trace", "exception");
    }

    private URI uri(String pathAndQuery) {
        return URI.create("http://localhost:" + gatewayPort + pathAndQuery);
    }

    /**
     * A new client per call, created after the Spring context has started: a
     * client built in a static initializer would load the JDK HTTP classes before
     * the gateway allows forwarding {@code Host}, and every proxied request would
     * fail for that reason instead of the refused connection under test.
     */
    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static ServerSocket openSocket() {
        try {
            return new ServerSocket(0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
