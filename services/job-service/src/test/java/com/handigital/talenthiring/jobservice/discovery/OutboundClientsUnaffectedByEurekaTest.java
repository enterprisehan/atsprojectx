package com.handigital.talenthiring.jobservice.discovery;

import com.handigital.talenthiring.jobservice.testsupport.EurekaStub;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With Eureka enabled and its credentials configured, the three outbound clients
 * (document-service, application-service, auth-service) are still the same three
 * beans, each calls its own configured base URL, forwards exactly the caller's
 * Authorization header, and never carries the registry's Basic credentials. Each
 * downstream is a 127.0.0.1 recorder; the Eureka stub only answers registration.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "test-support.downstream-stubs=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:${test.outbound.eureka-port}/eureka/",
        "eureka-registry.username=" + OutboundClientsUnaffectedByEurekaTest.USERNAME,
        "eureka-registry.password=${test.outbound.password}",
        "document-service.base-url=http://127.0.0.1:${test.outbound.document-port}",
        "application-service.base-url=http://127.0.0.1:${test.outbound.application-port}",
        "auth-service.base-url=http://127.0.0.1:${test.outbound.auth-port}"
})
@DirtiesContext
class OutboundClientsUnaffectedByEurekaTest {

    static final String USERNAME = "test-registry-client";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final String CALLER_TOKEN = "Bearer caller-" + UUID.randomUUID();

    private static final EurekaStub EUREKA = EurekaStub.start(USERNAME, PASSWORD);
    private static final Recorder DOCUMENT = new Recorder();
    private static final Recorder APPLICATION = new Recorder();
    private static final Recorder AUTH = new Recorder();

    static {
        System.setProperty("test.outbound.eureka-port", String.valueOf(EUREKA.port()));
        System.setProperty("test.outbound.password", PASSWORD);
        System.setProperty("test.outbound.document-port", String.valueOf(DOCUMENT.port()));
        System.setProperty("test.outbound.application-port", String.valueOf(APPLICATION.port()));
        System.setProperty("test.outbound.auth-port", String.valueOf(AUTH.port()));
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    @Qualifier("documentServiceRestClient")
    RestClient documentServiceRestClient;

    @Autowired
    @Qualifier("applicationServiceRestClient")
    RestClient applicationServiceRestClient;

    @Autowired
    @Qualifier("authServiceRestClient")
    RestClient authServiceRestClient;

    @AfterAll
    static void stopServers() {
        EUREKA.close();
        DOCUMENT.close();
        APPLICATION.close();
        AUTH.close();
        List.of("eureka-port", "password", "document-port", "application-port", "auth-port")
                .forEach(key -> System.clearProperty("test.outbound." + key));
    }

    @Test
    void stillExactlyTheThreeOutboundClientBeans() {
        assertThat(context.getBeansOfType(RestClient.class).keySet()).containsExactlyInAnyOrder(
                "documentServiceRestClient", "applicationServiceRestClient", "authServiceRestClient");
    }

    @Test
    void eachClientCallsItsOwnBaseUrlWithOnlyTheCallersAuthorization() {
        Map<RestClient, Recorder> clients = Map.of(
                documentServiceRestClient, DOCUMENT,
                applicationServiceRestClient, APPLICATION,
                authServiceRestClient, AUTH);

        clients.forEach((client, recorder) -> {
            client.get().uri("/probe").header(HttpHeaders.AUTHORIZATION, CALLER_TOKEN)
                    .retrieve().toBodilessEntity();
            assertThat(recorder.authorizations()).containsExactly(CALLER_TOKEN);
        });
    }

    @Test
    void noClientAddsCredentialsOfItsOwn() {
        List.of(documentServiceRestClient, applicationServiceRestClient, authServiceRestClient)
                .forEach(client -> client.get().uri("/no-auth").retrieve().toBodilessEntity());

        for (Recorder recorder : List.of(DOCUMENT, APPLICATION, AUTH)) {
            // "<none>": the request reached the recorder without any Authorization header.
            assertThat(recorder.authorizationsFor("/no-auth")).containsExactly("<none>");
        }
        for (Recorder recorder : List.of(DOCUMENT, APPLICATION, AUTH)) {
            assertThat(recorder.allAuthorizations()).isNotEmpty().noneMatch(value -> value.startsWith("Basic "));
        }
    }

    /** A 127.0.0.1 HTTP server that answers 200 and records each request's path and Authorization. */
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
            server.createContext("/", exchange -> {
                String authorization = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                seen.add(new Seen(exchange.getRequestURI().getPath(), authorization == null ? "<none>" : authorization));
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
        }

        int port() {
            return server.getAddress().getPort();
        }

        List<String> authorizations() {
            return seen.stream().filter(s -> s.path().equals("/probe")).map(Seen::authorization).toList();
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
