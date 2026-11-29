package com.handigital.talenthiring.candidateservice.discovery;

import com.handigital.talenthiring.candidateservice.client.DocumentServiceClient;
import com.handigital.talenthiring.candidateservice.client.DownloadedDocument;
import com.handigital.talenthiring.candidateservice.exception.ExternalServiceException;
import com.handigital.talenthiring.candidateservice.testsupport.EurekaStub;
import com.netflix.discovery.EurekaClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * With Eureka enabled, registered and holding its credentials, the outbound
 * DocumentServiceClient is still the same bean, calls its own configured static
 * base URL (document-service.base-url), forwards exactly the caller's Authorization
 * header (never the registry's Basic credentials), keeps its configured read timeout
 * and surfaces downstream errors the same way, with no Eureka lookup or load balancing.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "test-support.downstream-stubs=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:${test.outbound.eureka-port}/eureka/",
        "eureka-registry.username=" + OutboundClientsUnaffectedByEurekaTest.USERNAME,
        "eureka-registry.password=${test.outbound.password}",
        "document-service.base-url=http://127.0.0.1:${test.outbound.document-port}",
        "document-service.read-timeout=1s"
})
@DirtiesContext
class OutboundClientsUnaffectedByEurekaTest {

    static final String USERNAME = "test-registry-client";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final String CALLER_TOKEN = "Bearer caller-" + UUID.randomUUID();

    private static final EurekaStub EUREKA = EurekaStub.start(USERNAME, PASSWORD);
    private static final DocumentRecorder DOCUMENT_RECORDER = new DocumentRecorder();
    private static ApplicationContext appContext;

    static {
        System.setProperty("test.outbound.eureka-port", String.valueOf(EUREKA.port()));
        System.setProperty("test.outbound.password", PASSWORD);
        System.setProperty("test.outbound.document-port", String.valueOf(DOCUMENT_RECORDER.port()));
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    @Qualifier("documentServiceRestClient")
    RestClient documentServiceRestClient;

    @Autowired
    DocumentServiceClient documentServiceClient;

    @Autowired
    void setContext(ApplicationContext context) {
        this.context = context;
        appContext = context;
    }

    @AfterAll
    static void stopServers() {
        try {
            if (appContext != null) {
                try {
                    appContext.getBean(EurekaClient.class).shutdown();
                } catch (Exception ignored) {
                }
            }
        } finally {
            try {
                EUREKA.close();
                DOCUMENT_RECORDER.close();
            } finally {
                List.of("eureka-port", "password", "document-port")
                        .forEach(key -> System.clearProperty("test.outbound." + key));
                appContext = null;
            }
        }
    }

    @BeforeEach
    void registered() throws InterruptedException {
        // Eureka is really on and authenticated while the outbound client is exercised.
        EUREKA.await(r -> r.method().equals("POST") && r.status() == 204, Duration.ofSeconds(30));
    }

    @Test
    void stillExactlyTheConfiguredRestClientBean() {
        assertThat(context.getBeansOfType(RestClient.class).keySet())
                .containsExactly("documentServiceRestClient");
    }

    @Test
    void restClientCallsItsOwnBaseUrlWithOnlyCallersAuthorization() {
        documentServiceRestClient.get().uri("/probe").header(HttpHeaders.AUTHORIZATION, CALLER_TOKEN)
                .retrieve().toBodilessEntity();
        assertThat(DOCUMENT_RECORDER.authorizationsFor("/probe")).containsExactly(CALLER_TOKEN);
    }

    @Test
    void documentServiceClientPropagatesCallerAuthorizationAndNoEurekaCredentials() {
        UUID docId = UUID.randomUUID();
        DownloadedDocument doc = documentServiceClient.downloadDocument(docId, CALLER_TOKEN);

        assertThat(doc).isNotNull();
        assertThat(doc.originalFilename()).isEqualTo("test-resume.pdf");
        assertThat(new String(doc.data(), StandardCharsets.UTF_8)).isEqualTo("resume-bytes");

        assertThat(DOCUMENT_RECORDER.authorizationsFor("/api/v1/documents/" + docId))
                .containsExactly(CALLER_TOKEN);
        assertThat(DOCUMENT_RECORDER.authorizationsFor("/api/v1/documents/" + docId + "/download"))
                .containsExactly(CALLER_TOKEN);

        // Neither the registry password nor Basic credentials ever leak to document-service
        assertThat(DOCUMENT_RECORDER.allAuthorizations())
                .noneMatch(auth -> auth.startsWith("Basic "))
                .noneMatch(auth -> auth.contains(PASSWORD));
    }

    @Test
    void noClientAddsCredentialsOfItsOwn() {
        documentServiceRestClient.get().uri("/no-auth").retrieve().toBodilessEntity();

        assertThat(DOCUMENT_RECORDER.authorizationsFor("/no-auth")).containsExactly("<none>");
        assertThat(DOCUMENT_RECORDER.allAuthorizations()).isNotEmpty()
                .noneMatch(value -> value.startsWith("Basic "))
                .noneMatch(value -> value.contains(PASSWORD));
    }

    @Test
    void outboundCallsPerformNoEurekaLookup() {
        // Confirm that Eureka received registration, but never received queries for document-service
        assertThat(EUREKA.requests()).noneMatch(req -> req.path().toLowerCase().contains("document"));
    }

    @Test
    void clientKeepsItsConfiguredReadTimeout() {
        long started = System.nanoTime();
        assertThatThrownBy(() -> documentServiceRestClient.get().uri("/slow").retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class);
        // The recorder answers /slow after 4 s; the configured 1 s read timeout fires first.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void downstreamErrorsSurfaceUnchanged() {
        UUID docId = UUID.randomUUID();
        assertThatThrownBy(() -> documentServiceClient.downloadDocument(docId, "Bearer error-trigger"))
                .isInstanceOf(ExternalServiceException.class)
                .hasMessageContaining("document-service returned HTTP 503");
    }

    /**
     * A 127.0.0.1 HTTP server that simulates document-service: records each request's
     * path and Authorization header, answers document metadata and download endpoints,
     * delays on /slow (4 s), and returns 503 on error.
     */
    static final class DocumentRecorder implements AutoCloseable {

        private record Seen(String path, String authorization) {
        }

        private final HttpServer server;
        private final List<Seen> seen = new CopyOnWriteArrayList<>();

        DocumentRecorder() {
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String authorization = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                seen.add(new Seen(path, authorization == null ? "<none>" : authorization));

                if (path.equals("/slow")) {
                    try {
                        Thread.sleep(4_000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                    return;
                }

                if ("Bearer error-trigger".equals(authorization) || path.equals("/error")) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                    return;
                }

                if (path.endsWith("/download")) {
                    byte[] data = "resume-bytes".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/pdf");
                    exchange.sendResponseHeaders(200, data.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(data);
                    }
                    exchange.close();
                    return;
                }

                if (path.startsWith("/api/v1/documents/")) {
                    String meta = "{\"id\":\"" + UUID.randomUUID()
                            + "\",\"originalFilename\":\"test-resume.pdf\",\"contentType\":\"application/pdf\",\"fileSize\":12}";
                    byte[] data = meta.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, data.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(data);
                    }
                    exchange.close();
                    return;
                }

                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
        }

        int port() {
            return server.getAddress().getPort();
        }

        List<String> allAuthorizations() {
            return seen.stream().map(Seen::authorization).toList();
        }

        List<String> authorizationsFor(String path) {
            return seen.stream().filter(s -> s.path().equals(path)).map(Seen::authorization).toList();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
