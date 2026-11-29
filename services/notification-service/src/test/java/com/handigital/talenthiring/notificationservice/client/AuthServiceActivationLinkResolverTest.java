package com.handigital.talenthiring.notificationservice.client;

import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException;
import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** The resolver fails closed and never leaks the link it handles. */
@ExtendWith(OutputCaptureExtension.class)
class AuthServiceActivationLinkResolverTest {

    private static final KeyPair KEYS = ServiceTokens.rsa(2048);
    private static final String LINK =
            "https://careers.example.test/candidate/activate?token=AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();

    private String startAuth(int status, String body) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private static AuthServiceActivationLinkResolver resolver(String baseUrl, boolean withKey) {
        return new AuthServiceActivationLinkResolver(RestClient.builder().baseUrl(baseUrl == null ? "" : baseUrl).build(),
                withKey ? KEYS.getPrivate() : null, baseUrl != null);
    }

    @Test
    void returnsTheLinkAuthHandsOut_withoutLoggingIt(CapturedOutput output) throws Exception {
        String base = startAuth(200, "{\"url\":\"" + LINK + "\"}");
        assertEquals(LINK, resolver(base, true).resolve("tenant-a", "activation", "cact-0123456789abcdef0123456789abcdef"));
        assertFalse(output.getAll().contains("AbCdEfGhIjKl"), "token logged");
    }

    @Test
    void notAvailable404_isLinkNotAvailable_final() throws Exception {
        String base = startAuth(404, "{\"error\":\"LINK_NOT_AVAILABLE\"}");
        SecureLinkException failure = assertThrows(SecureLinkException.class, () ->
                resolver(base, true).resolve("tenant-a", "activation", "cact-0123456789abcdef0123456789abcdef"));
        assertEquals(SecureLinkException.Code.LINK_NOT_AVAILABLE, failure.getCode());
        assertFalse(failure.getMessage().contains("cact-"));
    }

    @Test
    void authError5xx_isTransient_andThrowsWithoutEchoingAnything() throws Exception {
        for (int status : new int[]{500, 502, 503}) {
            stop();
            String base = startAuth(status, "{\"url\":\"" + LINK + "\"}");
            // A plain exception, not LINK_NOT_AVAILABLE: SecureLinkService turns it into the retryable LINK_NOT_RESOLVED.
            RuntimeException failure = assertThrows(RuntimeException.class, () ->
                    resolver(base, true).resolve("tenant-a", "activation", "cact-0123456789abcdef0123456789abcdef"));
            assertEquals(IllegalStateException.class, failure.getClass(), "a 5xx must stay retryable");
            assertFalse(failure.getMessage().contains("cact-"));
            assertFalse(failure.getMessage().contains("AbCdEf"));
        }
    }

    @Test
    void readTimeout_isTransient(CapturedOutput output) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setReadTimeout(Duration.ofMillis(200));
        RestClient slow = RestClient.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .requestFactory(timeouts).build();

        RuntimeException failure = assertThrows(RuntimeException.class, () ->
                new AuthServiceActivationLinkResolver(slow, KEYS.getPrivate(), true)
                        .resolve("tenant-a", "activation", "cact-0123456789abcdef0123456789abcdef"));
        // A plain client exception (never LINK_NOT_AVAILABLE), so it is retried.
        assertFalse(failure instanceof SecureLinkException);
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertInstanceOf(SocketTimeoutException.class, root);
        assertFalse(output.getAll().contains("cact-0123456789abcdef"));
    }

    @Test
    void connectionFailure_isTransient() throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        RuntimeException failure = assertThrows(RuntimeException.class, () ->
                resolver("http://127.0.0.1:" + closedPort, true)
                        .resolve("tenant-a", "activation", "cact-0123456789abcdef0123456789abcdef"));
        assertInstanceOf(ResourceAccessException.class, failure);
    }

    @Test
    void unconfigured_failsClosedWithoutCallingAnyone() throws Exception {
        String base = startAuth(200, "{\"url\":\"" + LINK + "\"}");
        assertNull(resolver(base, false).resolve("tenant-a", "activation", "cact-0123456789abcdef0123456789abcdef"));
        assertNull(resolver(null, true).resolve("tenant-a", "activation", "cact-0123456789abcdef0123456789abcdef"));
        assertEquals(0, calls.get());
    }

    @Test
    void onlyTheActivationLinkIsResolved() throws Exception {
        String base = startAuth(200, "{\"url\":\"" + LINK + "\"}");
        assertNull(resolver(base, true).resolve("tenant-a", "review", "cact-0123456789abcdef0123456789abcdef"));
        assertEquals(0, calls.get());
    }
}
