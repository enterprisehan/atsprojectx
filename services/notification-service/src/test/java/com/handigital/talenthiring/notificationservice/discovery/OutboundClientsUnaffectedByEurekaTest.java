package com.handigital.talenthiring.notificationservice.discovery;

import com.handigital.talenthiring.notificationservice.client.AuthServiceActivationLinkResolver;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException;
import com.handigital.talenthiring.notificationservice.testsupport.EurekaStub;
import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * With Eureka enabled, registered and holding its credentials, notification-service's
 * one outbound integration (the auth-service activation-link resolver) is unchanged:
 * same bean, its own configured base URL and path, only its own RS256 service token
 * (never the registry's Basic credentials), the same read timeout and the same
 * error mapping. Auth is a 127.0.0.1 recorder; the Eureka stub only answers
 * registration. This service defines no RestClient bean, and Eureka adds none.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "test-support.downstream-stubs=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:${test.outbound.eureka-port}/eureka/",
        "eureka-registry.username=" + OutboundClientsUnaffectedByEurekaTest.USERNAME,
        "eureka-registry.password=${test.outbound.password}",
        "auth-service.base-url=http://127.0.0.1:${test.outbound.auth-port}",
        "auth-service.read-timeout=1s"
})
@DirtiesContext
class OutboundClientsUnaffectedByEurekaTest {

    static final String USERNAME = "test-registry-client";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final String LINK_REF = "cact-0123456789abcdef0123456789abcdef";
    private static final String LINK = "https://localhost/candidate/activate?token=t-" + UUID.randomUUID();
    private static final KeyPair NOTIFICATION_KEYS = ServiceTokens.rsa(2048);

    private static final EurekaStub EUREKA = EurekaStub.start(USERNAME, PASSWORD);
    private static final FakeAuth AUTH = new FakeAuth();

    static {
        System.setProperty("test.outbound.eureka-port", String.valueOf(EUREKA.port()));
        System.setProperty("test.outbound.password", PASSWORD);
        System.setProperty("test.outbound.auth-port", String.valueOf(AUTH.port()));
    }

    @DynamicPropertySource
    static void notificationServiceKey(DynamicPropertyRegistry registry) {
        registry.add("notification-service.service-token.private-key", () -> "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(NOTIFICATION_KEYS.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n");
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    AuthServiceActivationLinkResolver resolver;

    @AfterAll
    static void stopServers() {
        EUREKA.close();
        AUTH.close();
        List.of("eureka-port", "password", "auth-port")
                .forEach(key -> System.clearProperty("test.outbound." + key));
    }

    @BeforeEach
    void registered() throws InterruptedException {
        // Eureka is really on and authenticated while the outbound client is exercised.
        EUREKA.await(r -> r.method().equals("POST") && r.status() == 204, Duration.ofSeconds(30));
        AUTH.respond(200, "{\"url\":\"" + LINK + "\"}", Duration.ZERO);
    }

    @Test
    void stillExactlyTheResolverBean_andNoRestClientBeanAppears() {
        assertThat(context.getBeansOfType(AuthServiceActivationLinkResolver.class)).hasSize(1);
        assertThat(context.getBeansOfType(RestClient.class)).isEmpty();
    }

    @Test
    void resolverCallsItsOwnBaseUrlWithOnlyItsOwnServiceToken() {
        assertThat(resolver.resolve("tenant-a", "activation", LINK_REF)).isEqualTo(LINK);

        FakeAuth.Seen call = AUTH.last();
        assertThat(call.path()).isEqualTo(AuthServiceActivationLinkResolver.PATH);
        assertThat(call.authorization()).startsWith("Bearer ").doesNotContain(PASSWORD);
        Claims claims = Jwts.parser().verifyWith(NOTIFICATION_KEYS.getPublic()).build()
                .parseSignedClaims(call.authorization().substring("Bearer ".length())).getPayload();
        assertThat(claims.getIssuer()).isEqualTo(AuthServiceActivationLinkResolver.ISSUER);
        assertThat(claims.getAudience()).containsExactly(AuthServiceActivationLinkResolver.AUDIENCE);
        assertThat(claims.get("scope", String.class)).isEqualTo(AuthServiceActivationLinkResolver.SCOPE);
        assertThat(claims.get("tenantId", String.class)).isEqualTo("tenant-a");

        assertThat(AUTH.authorizations()).isNotEmpty().noneMatch(value -> value.startsWith("Basic "));
    }

    @Test
    void errorMappingIsUnchanged_notAvailableIsFinal() {
        AUTH.respond(404, "", Duration.ZERO);

        assertThatThrownBy(() -> resolver.resolve("tenant-a", "activation", LINK_REF))
                .isInstanceOfSatisfying(SecureLinkException.class,
                        e -> assertThat(e.getCode()).isEqualTo(SecureLinkException.Code.LINK_NOT_AVAILABLE));
    }

    @Test
    void configuredReadTimeoutStillApplies() {
        AUTH.respond(200, "{\"url\":\"" + LINK + "\"}", Duration.ofSeconds(4));
        long started = System.nanoTime();

        // A plain client exception (never LINK_NOT_AVAILABLE), so delivery retries it.
        assertThatThrownBy(() -> resolver.resolve("tenant-a", "activation", LINK_REF))
                .isNotInstanceOf(SecureLinkException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }

    /** A 127.0.0.1 stand-in for auth-service's resolver: configurable answer, records path and Authorization. */
    static final class FakeAuth implements AutoCloseable {

        record Seen(String path, String authorization) {
        }

        private final HttpServer server;
        private final List<Seen> seen = new CopyOnWriteArrayList<>();
        private volatile int status = 200;
        private volatile String body = "";
        private volatile Duration delay = Duration.ZERO;

        FakeAuth() {
            try {
                server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                String authorization = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                seen.add(new Seen(exchange.getRequestURI().getPath(), authorization == null ? "<none>" : authorization));
                exchange.getRequestBody().readAllBytes();
                try {
                    Thread.sleep(delay.toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                byte[] response = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length == 0 ? -1 : response.length);
                if (response.length > 0) {
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(response);
                    }
                }
                exchange.close();
            });
            server.start();
        }

        void respond(int status, String body, Duration delay) {
            this.status = status;
            this.body = body;
            this.delay = delay;
        }

        int port() {
            return server.getAddress().getPort();
        }

        Seen last() {
            return seen.getLast();
        }

        List<String> authorizations() {
            return seen.stream().map(Seen::authorization).toList();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
