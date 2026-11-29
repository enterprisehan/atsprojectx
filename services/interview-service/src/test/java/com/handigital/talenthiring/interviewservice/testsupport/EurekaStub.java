package com.handigital.talenthiring.interviewservice.testsupport;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * A stand-in for discovery-server's registry API on 127.0.0.1, for tests that run
 * the real Eureka client: it records every request and answers like the secured
 * server (401 with its JSON error body unless the expected Basic credentials are
 * sent; 204 for a registration, 200 otherwise). Never logs a header.
 */
public final class EurekaStub implements AutoCloseable {

    public record Request(String method, String path, String authorization, String body, int status) {
    }

    private final HttpServer server;
    private final String expectedAuthorization;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private volatile boolean rejectAll;

    private EurekaStub(String username, String password) throws IOException {
        this.expectedAuthorization = basic(username, password);
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        this.server.createContext("/eureka/", this::handle);
        this.server.start();
    }

    public static EurekaStub start(String username, String password) {
        try {
            return new EurekaStub(username, password);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String basic(String username, String password) {
        return "Basic " + Base64.getEncoder()
                .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** From now on every request is answered 401, as for wrong credentials. */
    public void rejectAll(boolean reject) {
        this.rejectAll = reject;
    }

    /** Polls until a recorded request matches, or fails after the timeout. */
    public Request await(Predicate<Request> condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            Optional<Request> match = requests.stream().filter(condition).findFirst();
            if (match.isPresent()) {
                return match.get();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("No matching Eureka request within " + timeout + "; received "
                + requests.stream().map(r -> r.method() + " " + r.path() + " -> " + r.status()).toList());
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body;
        try (InputStream in = exchange.getRequestBody()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        String method = exchange.getRequestMethod();
        int status;
        byte[] response = new byte[0];
        if (rejectAll || !expectedAuthorization.equals(authorization)) {
            status = 401;
            response = "{\"status\":401,\"error\":\"AUTH_ERROR\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        } else if ("POST".equals(method)) {
            status = 204;
        } else if ("GET".equals(method)) {
            status = 200;
            response = "{\"applications\":{\"versions__delta\":\"1\",\"apps__hashcode\":\"\",\"application\":[]}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        } else {
            status = 200;
        }
        requests.add(new Request(method, exchange.getRequestURI().getPath(), authorization, body, status));
        exchange.sendResponseHeaders(status, response.length);
        if (response.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        } else {
            exchange.getResponseBody().close();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
