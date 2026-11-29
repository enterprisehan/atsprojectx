package com.handigital.talenthiring.offerservice.testsupport;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * A local stand-in for Notification Service's POST /internal/v1/notifications
 * (JDK HttpServer on 127.0.0.1, random port — no real service, no internet).
 * Records every request exactly as received and answers with a scripted
 * status, body and optional delay.
 */
public final class FakeNotificationService implements AutoCloseable {

    /** One request as it arrived. Header names are lower-cased. */
    public record Received(String method, String path, Map<String, List<String>> headers, String body) {

        public String header(String name) {
            List<String> values = headers.get(name.toLowerCase());
            return values == null || values.isEmpty() ? null : values.getFirst();
        }
    }

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile int status = 202;
    private volatile String responseBody = "{\"status\":\"ACCEPTED\",\"message\":\"Notification accepted.\"}";
    private volatile long delayMillis;

    public FakeNotificationService() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "fake-notification-service");
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/", this::handle);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public FakeNotificationService respond(int status, String body) {
        this.status = status;
        this.responseBody = body;
        return this;
    }

    public FakeNotificationService delay(long millis) {
        this.delayMillis = millis;
        return this;
    }

    public void reset() {
        received.clear();
        status = 202;
        responseBody = "{\"status\":\"ACCEPTED\",\"message\":\"Notification accepted.\"}";
        delayMillis = 0;
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, List<String>> headers = new java.util.HashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(), List.copyOf(values)));
        received.add(new Received(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), Map.copyOf(headers), body));
        try {
            if (delayMillis > 0) {
                Thread.sleep(delayMillis);
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (InterruptedException | IOException ignored) {
            // Client gave up (timeout test) or the server is stopping.
        } finally {
            exchange.close();
        }
    }
}
