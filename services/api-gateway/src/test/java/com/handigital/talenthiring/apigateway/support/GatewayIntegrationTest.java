package com.handigital.talenthiring.apigateway.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

/**
 * Boots the real gateway on random ports, with every service URL pointed at a
 * {@link StubUpstream}, and sends real HTTP requests through it. The stubs are
 * shared by all subclasses (one Spring context) and reset before each test.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public abstract class GatewayIntegrationTest {

    protected static final StubUpstream AUTH = StubUpstream.start("auth");
    protected static final StubUpstream JOB = StubUpstream.start("job");
    protected static final StubUpstream CANDIDATE = StubUpstream.start("candidate");
    protected static final StubUpstream APPLICATION = StubUpstream.start("application");
    protected static final StubUpstream DOCUMENT = StubUpstream.start("document");
    protected static final StubUpstream INTERVIEW = StubUpstream.start("interview");
    protected static final StubUpstream OFFER = StubUpstream.start("offer");
    protected static final StubUpstream AI = StubUpstream.start("ai");
    protected static final StubUpstream AUDIT = StubUpstream.start("audit");
    protected static final StubUpstream LEGACY = StubUpstream.start("legacy");

    private static final List<StubUpstream> UPSTREAMS =
            List.of(AUTH, JOB, CANDIDATE, APPLICATION, DOCUMENT, INTERVIEW, OFFER, AI, AUDIT, LEGACY);

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Created on first use, never in a static initializer of this class. The JDK
     * reads {@code jdk.httpclient.allowRestrictedHeaders} once, when its HTTP
     * client classes first load; the gateway sets that property (to allow
     * forwarding {@code Host}) while Spring starts. Building a client before the
     * context exists would freeze the JDK default and make every proxied request
     * fail when a test class runs first in its JVM.
     */
    private static final class Client {
        static final HttpClient INSTANCE = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    @LocalServerPort
    protected int gatewayPort;

    @DynamicPropertySource
    static void upstreams(DynamicPropertyRegistry registry) {
        registry.add(TestIsolation.DOWNSTREAM_STUBS_PROPERTY, () -> "true");
        for (StubUpstream upstream : UPSTREAMS) {
            registry.add("gateway.services." + upstream.name(), upstream::url);
        }
    }

    @BeforeEach
    void resetUpstreams() {
        UPSTREAMS.forEach(StubUpstream::reset);
    }

    /** Names of the upstreams that received at least one request, in declaration order. */
    protected static List<String> upstreamsHit() {
        return UPSTREAMS.stream().filter(upstream -> !upstream.requests().isEmpty()).map(StubUpstream::name).toList();
    }

    protected HttpResponse<String> send(String method, String pathAndQuery) {
        return send(method, pathAndQuery, Map.of(), null);
    }

    protected HttpResponse<String> send(String method, String pathAndQuery, Map<String, String> headers, String body) {
        return sendTo(gatewayPort, method, pathAndQuery, headers, body);
    }

    protected HttpResponse<String> sendTo(int port, String method, String pathAndQuery, Map<String, String> headers,
                                          String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + pathAndQuery))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        headers.forEach(request::header);
        try {
            return Client.INSTANCE.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Sends raw bytes through the gateway and reads the response as raw bytes. */
    protected HttpResponse<byte[]> sendBytes(String method, String pathAndQuery, Map<String, String> headers,
                                             byte[] body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + gatewayPort + pathAndQuery))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach(request::header);
        try {
            return Client.INSTANCE.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    protected static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }
}
