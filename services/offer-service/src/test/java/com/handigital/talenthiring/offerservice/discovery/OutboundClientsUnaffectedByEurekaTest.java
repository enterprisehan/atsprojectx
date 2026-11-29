package com.handigital.talenthiring.offerservice.discovery;

import com.handigital.talenthiring.offerservice.testsupport.EurekaStub;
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
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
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
 * With Eureka enabled, registered and holding its credentials, the four outbound
 * clients (application, candidate, job and notification service) are still the
 * same beans, call their own configured base URLs, forward exactly the caller's
 * Authorization header (never the registry's Basic credentials), keep their
 * configured read timeout and surface downstream errors the same way.
 * Downstream services are 127.0.0.1 recorders; the Eureka stub only answers
 * registration.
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
        "job-service.base-url=http://127.0.0.1:${test.outbound.job-port}",
        "notification-service.base-url=http://127.0.0.1:${test.outbound.notification-port}",
        "application-service.read-timeout=1s",
        "candidate-service.read-timeout=1s",
        "job-service.read-timeout=1s",
        "notification-service.read-timeout=1s"
})
@DirtiesContext
class OutboundClientsUnaffectedByEurekaTest {

    static final String USERNAME = "test-registry-client";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final String CALLER_TOKEN = "Bearer caller-" + UUID.randomUUID();

    private static final EurekaStub EUREKA = EurekaStub.start(USERNAME, PASSWORD);
    private static final Recorder APPLICATION = new Recorder();
    private static final Recorder CANDIDATE = new Recorder();
    private static final Recorder JOB = new Recorder();
    private static final Recorder NOTIFICATION = new Recorder();

    static {
        System.setProperty("test.outbound.eureka-port", String.valueOf(EUREKA.port()));
        System.setProperty("test.outbound.password", PASSWORD);
        System.setProperty("test.outbound.application-port", String.valueOf(APPLICATION.port()));
        System.setProperty("test.outbound.candidate-port", String.valueOf(CANDIDATE.port()));
        System.setProperty("test.outbound.job-port", String.valueOf(JOB.port()));
        System.setProperty("test.outbound.notification-port", String.valueOf(NOTIFICATION.port()));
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
    @Qualifier("jobServiceRestClient")
    RestClient jobServiceRestClient;

    @Autowired
    @Qualifier("notificationServiceRestClient")
    RestClient notificationServiceRestClient;

    @AfterAll
    static void stopServers() {
        EUREKA.close();
        List.of(APPLICATION, CANDIDATE, JOB, NOTIFICATION).forEach(Recorder::close);
        List.of("eureka-port", "password", "application-port", "candidate-port", "job-port", "notification-port")
                .forEach(key -> System.clearProperty("test.outbound." + key));
    }

    @BeforeEach
    void registered() throws InterruptedException {
        // Eureka is really on and authenticated while the outbound clients are exercised.
        EUREKA.await(r -> r.method().equals("POST") && r.status() == 204, Duration.ofSeconds(30));
    }

    private Map<RestClient, Recorder> clients() {
        Map<RestClient, Recorder> clients = new LinkedHashMap<>();
        clients.put(applicationServiceRestClient, APPLICATION);
        clients.put(candidateServiceRestClient, CANDIDATE);
        clients.put(jobServiceRestClient, JOB);
        clients.put(notificationServiceRestClient, NOTIFICATION);
        return clients;
    }

    @Test
    void stillExactlyTheFourOutboundClientBeans() {
        assertThat(context.getBeansOfType(RestClient.class).keySet()).containsExactlyInAnyOrder(
                "applicationServiceRestClient", "candidateServiceRestClient",
                "jobServiceRestClient", "notificationServiceRestClient");
    }

    @Test
    void eachClientCallsItsOwnBaseUrlWithOnlyTheCallersAuthorization() {
        clients().forEach((client, recorder) -> {
            client.get().uri("/probe").header(HttpHeaders.AUTHORIZATION, CALLER_TOKEN)
                    .retrieve().toBodilessEntity();
            assertThat(recorder.authorizationsFor("/probe")).containsExactly(CALLER_TOKEN);
        });
    }

    @Test
    void noClientAddsCredentialsOfItsOwn() {
        clients().keySet().forEach(client -> client.get().uri("/no-auth").retrieve().toBodilessEntity());

        for (Recorder recorder : clients().values()) {
            // "<none>": the request reached the recorder without any Authorization header.
            assertThat(recorder.authorizationsFor("/no-auth")).containsExactly("<none>");
            assertThat(recorder.allAuthorizations()).isNotEmpty()
                    .noneMatch(value -> value.startsWith("Basic "))
                    .noneMatch(value -> value.contains(PASSWORD));
        }
    }

    @Test
    void eachClientKeepsItsConfiguredReadTimeout() {
        for (RestClient client : clients().keySet()) {
            long started = System.nanoTime();
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().toBodilessEntity())
                    .isInstanceOf(ResourceAccessException.class);
            // The recorder answers /slow after 4 s; the configured 1 s read timeout fires first.
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        }
    }

    @Test
    void downstreamErrorsSurfaceUnchanged() {
        for (RestClient client : clients().keySet()) {
            assertThatThrownBy(() -> client.get().uri("/error").retrieve().toBodilessEntity())
                    .isInstanceOfSatisfying(HttpServerErrorException.class,
                            e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        }
    }

    /**
     * A 127.0.0.1 HTTP server that records each request's path and Authorization and
     * answers 200, except /slow (200 after 4 s) and /error (503).
     */
    static final class Recorder implements AutoCloseable {

        private record Seen(String path, String authorization) {
        }

        private final HttpServer server;
        private final List<Seen> seen = new CopyOnWriteArrayList<>();

        Recorder() {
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
                }
                exchange.sendResponseHeaders(path.equals("/error") ? 503 : 200, -1);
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
