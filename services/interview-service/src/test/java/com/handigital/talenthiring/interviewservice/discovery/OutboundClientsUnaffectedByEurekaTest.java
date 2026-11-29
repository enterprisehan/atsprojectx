package com.handigital.talenthiring.interviewservice.discovery;

import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.AuthServiceClient;
import com.handigital.talenthiring.interviewservice.client.CandidateServiceClient;
import com.handigital.talenthiring.interviewservice.testsupport.EurekaStub;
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
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * With Eureka enabled, registered and holding its credentials, the outbound
 * clients (application, candidate, auth; job is pinned below and covered by
 * JobServiceClientImplTest) are still the same beans, call their own
 * configured static base URLs, forward exactly the caller's Authorization header
 * (never the registry's Basic credentials), keep their configured read timeout and
 * surface downstream errors the same way, with no Eureka lookup or load balancing.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "test-support.downstream-stubs=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:${test.outbound.eureka-port}/eureka/",
        "eureka-registry.username=" + OutboundClientsUnaffectedByEurekaTest.USERNAME,
        "eureka-registry.password=${test.outbound.password}",
        "application-service.base-url=http://127.0.0.1:${test.outbound.application-port}",
        "candidate-service.base-url=http://127.0.0.1:${test.outbound.candidate-port}",
        "auth-service.base-url=http://127.0.0.1:${test.outbound.auth-port}",
        "application-service.read-timeout=1s",
        "candidate-service.read-timeout=1s"
})
@DirtiesContext
class OutboundClientsUnaffectedByEurekaTest {

    static final String USERNAME = "test-registry-client";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final String CALLER_TOKEN = "Bearer caller-" + UUID.randomUUID();

    private static final EurekaStub EUREKA = EurekaStub.start(USERNAME, PASSWORD);
    private static final ApplicationRecorder APPLICATION = new ApplicationRecorder();
    private static final CandidateRecorder CANDIDATE = new CandidateRecorder();
    private static final AuthRecorder AUTH = new AuthRecorder();
    private static ApplicationContext appContext;

    static {
        System.setProperty("test.outbound.eureka-port", String.valueOf(EUREKA.port()));
        System.setProperty("test.outbound.password", PASSWORD);
        System.setProperty("test.outbound.application-port", String.valueOf(APPLICATION.port()));
        System.setProperty("test.outbound.candidate-port", String.valueOf(CANDIDATE.port()));
        System.setProperty("test.outbound.auth-port", String.valueOf(AUTH.port()));
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    @Qualifier("applicationServiceRestClient")
    RestClient applicationServiceRestClient;

    @Autowired
    @Qualifier("candidateServiceRestClient")
    RestClient candidateServiceRestClient;

    @Autowired
    @Qualifier("authServiceRestClient")
    RestClient authServiceRestClient;

    @Autowired
    ApplicationServiceClient applicationServiceClient;

    @Autowired
    CandidateServiceClient candidateServiceClient;

    @Autowired
    AuthServiceClient authServiceClient;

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
                APPLICATION.close();
                CANDIDATE.close();
                AUTH.close();
            } finally {
                List.of("eureka-port", "password", "application-port", "candidate-port", "auth-port")
                        .forEach(key -> System.clearProperty("test.outbound." + key));
                appContext = null;
            }
        }
    }

    @BeforeEach
    void registered() throws InterruptedException {
        // Eureka is really on and authenticated while the outbound clients are exercised.
        EUREKA.await(r -> r.method().equals("POST") && r.status() == 204, Duration.ofSeconds(30));
    }

    private Map<RestClient, BaseRecorder> restClients() {
        Map<RestClient, BaseRecorder> clients = new LinkedHashMap<>();
        clients.put(applicationServiceRestClient, APPLICATION);
        clients.put(candidateServiceRestClient, CANDIDATE);
        clients.put(authServiceRestClient, AUTH);
        return clients;
    }

    @Test
    void stillExactlyTheFourOutboundClientBeans() {
        assertThat(context.getBeansOfType(RestClient.class).keySet()).containsExactlyInAnyOrder(
                "applicationServiceRestClient", "candidateServiceRestClient", "authServiceRestClient",
                "jobServiceRestClient");
    }

    @Test
    void eachClientCallsItsOwnBaseUrlWithOnlyTheCallersAuthorization() {
        restClients().forEach((client, recorder) -> {
            client.get().uri("/probe").header(HttpHeaders.AUTHORIZATION, CALLER_TOKEN)
                    .retrieve().toBodilessEntity();
            assertThat(recorder.authorizationsFor("/probe")).containsExactly(CALLER_TOKEN);
        });
    }

    @Test
    void noClientAddsCredentialsOfItsOwn() {
        restClients().keySet().forEach(client -> client.get().uri("/no-auth").retrieve().toBodilessEntity());

        for (BaseRecorder recorder : restClients().values()) {
            assertThat(recorder.authorizationsFor("/no-auth")).containsExactly("<none>");
            assertThat(recorder.allAuthorizations()).isNotEmpty()
                    .noneMatch(value -> value.startsWith("Basic "))
                    .noneMatch(value -> value.contains(PASSWORD));
        }
    }

    @Test
    void applicationServiceClientPropagatesCallerAuthorizationAndNoEurekaCredentials() {
        UUID appId = UUID.randomUUID();
        var application = applicationServiceClient.findApplication(appId, CALLER_TOKEN);

        assertThat(application).isPresent();
        assertThat(application.get().applicationId()).isEqualTo(appId);
        assertThat(APPLICATION.authorizationsFor("/api/v1/applications/" + appId))
                .containsExactly(CALLER_TOKEN);

        assertThat(APPLICATION.allAuthorizations())
                .noneMatch(auth -> auth.startsWith("Basic "))
                .noneMatch(auth -> auth.contains(PASSWORD));
    }

    @Test
    void candidateServiceClientPropagatesCallerAuthorizationAndNoEurekaCredentials() {
        var candidate = candidateServiceClient.findCandidate(42, CALLER_TOKEN);

        assertThat(candidate).isPresent();
        assertThat(candidate.get().id()).isEqualTo(42);
        assertThat(candidate.get().name()).isEqualTo("Test Candidate");

        assertThat(CANDIDATE.authorizationsFor("/api/v1/candidates/42"))
                .containsExactly(CALLER_TOKEN);

        assertThat(CANDIDATE.allAuthorizations())
                .noneMatch(auth -> auth.startsWith("Basic "))
                .noneMatch(auth -> auth.contains(PASSWORD));
    }

    @Test
    void authServiceClientPropagatesCallerAuthorizationAndNoEurekaCredentials() {
        String email = authServiceClient.resolveEmail(100, CALLER_TOKEN);

        assertThat(email).isEqualTo("panelist@example.com");
        assertThat(AUTH.authorizationsFor("/api/v1/users/me"))
                .containsExactly(CALLER_TOKEN);

        assertThat(AUTH.allAuthorizations())
                .noneMatch(auth -> auth.startsWith("Basic "))
                .noneMatch(auth -> auth.contains(PASSWORD));
    }

    @Test
    void outboundCallsPerformNoEurekaLookup() {
        // Confirm that Eureka received registration, but never received queries for downstream services
        assertThat(EUREKA.requests()).noneMatch(req -> {
            String p = req.path().toLowerCase();
            return p.contains("application") || p.contains("candidate") || p.contains("auth") || p.contains("user");
        });
    }

    @Test
    void clientKeepsItsConfiguredReadTimeout() {
        long started = System.nanoTime();
        assertThatThrownBy(() -> applicationServiceRestClient.get().uri("/slow").retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class);
        // The recorder answers /slow after 4 s; the configured 1 s read timeout fires first.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void downstreamErrorsSurfaceUnchanged() {
        assertThatThrownBy(() -> applicationServiceRestClient.get().uri("/error").retrieve().toBodilessEntity())
                .isInstanceOfSatisfying(HttpServerErrorException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
    }

    // ----------------------------------------------------------- HTTP Recorders

    abstract static class BaseRecorder implements AutoCloseable {
        private record Seen(String path, String authorization) {
        }

        protected final HttpServer server;
        private final List<Seen> seen = new CopyOnWriteArrayList<>();

        BaseRecorder() {
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.setExecutor(Executors.newCachedThreadPool());
        }

        protected void record(String path, String auth) {
            seen.add(new Seen(path, auth == null ? "<none>" : auth));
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

    static final class ApplicationRecorder extends BaseRecorder {
        ApplicationRecorder() {
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String auth = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                record(path, auth);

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

                if (path.equals("/error")) {
                    exchange.sendResponseHeaders(503, -1);
                    exchange.close();
                    return;
                }

                if (path.startsWith("/api/v1/applications/")) {
                    String sub = path.substring("/api/v1/applications/".length());
                    String appIdStr = sub.contains("/") ? sub.substring(0, sub.indexOf('/')) : sub;
                    String json = "{\"status\":\"success\",\"message\":\"Found\",\"data\":{\"id\":\""
                            + appIdStr + "\",\"candidateId\":10,\"jobId\":\"" + UUID.randomUUID()
                            + "\",\"status\":\"APPLIED\"}}";
                    byte[] data = json.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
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
    }

    static final class CandidateRecorder extends BaseRecorder {
        CandidateRecorder() {
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String auth = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                record(path, auth);

                if (path.startsWith("/api/v1/candidates/")) {
                    String json = "{\"data\":{\"id\":42,\"name\":\"Test Candidate\",\"email\":\"test@candidate.com\",\"mobile\":\"1234567890\"}}";
                    byte[] data = json.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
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
    }

    static final class AuthRecorder extends BaseRecorder {
        AuthRecorder() {
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String auth = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                record(path, auth);

                if (path.equals("/api/v1/users/me")) {
                    String json = "{\"user\":{\"id\":100,\"email\":\"panelist@example.com\"}}";
                    byte[] data = json.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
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
    }
}
