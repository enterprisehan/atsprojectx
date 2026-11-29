package com.handigital.talenthiring.apigateway.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A stand-in for one downstream service: a JDK {@link HttpServer} that records
 * every request exactly as received and answers with a configurable response.
 * By default it returns {@code 200 {"upstream":"<name>"}} so a test can tell
 * which service a request reached.
 */
public final class StubUpstream {

    private static final Map<String, String> JSON_CONTENT_TYPE = Map.of("Content-Type", "application/json");

    private final String name;
    private final HttpServer server;
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private volatile StubResponse response;
    private volatile Duration delay = Duration.ZERO;

    private StubUpstream(String name) {
        this.name = name;
        this.response = defaultResponse();
        try {
            this.server = HttpServer.create(new InetSocketAddress(LoopbackUrls.LOOPBACK_HOST, 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        // One thread per request, so a delayed response never holds up the next request.
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "stub-" + name);
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
    }

    public static StubUpstream start(String name) {
        return new StubUpstream(name);
    }

    public String name() {
        return name;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String url() {
        return "http://" + LoopbackUrls.LOOPBACK_HOST + ":" + server.getAddress().getPort();
    }

    /** Answer every following request with this status, JSON body and Set-Cookie values. */
    public void respondWith(int status, String body, String... setCookies) {
        this.response = new StubResponse(status, JSON_CONTENT_TYPE, List.of(setCookies),
                body.getBytes(StandardCharsets.UTF_8));
    }

    /** Answer every following request with exactly these headers and body bytes. */
    public void respondWith(int status, Map<String, String> headers, byte[] body) {
        this.response = new StubResponse(status, Map.copyOf(headers), List.of(), body.clone());
    }

    /** Wait this long before answering each following request (a slow service). */
    public void respondAfter(Duration delay) {
        this.delay = delay;
    }

    public void reset() {
        requests.clear();
        delay = Duration.ZERO;
        response = defaultResponse();
    }

    public List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    /** The single request this upstream received; fails if it received none or several. */
    public RecordedRequest onlyRequest() {
        assertThat(requests).as("requests received by %s", name).hasSize(1);
        return requests.getFirst();
    }

    @Override
    public String toString() {
        return name;
    }

    private StubResponse defaultResponse() {
        return new StubResponse(200, JSON_CONTENT_TYPE, List.of(),
                ("{\"upstream\":\"" + name + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            byte[] body;
            try (InputStream in = exchange.getRequestBody()) {
                body = in.readAllBytes();
            }
            String rawQuery = exchange.getRequestURI().getRawQuery();
            String rawPathAndQuery = exchange.getRequestURI().getRawPath() + (rawQuery == null ? "" : "?" + rawQuery);
            Map<String, List<String>> headers = new LinkedHashMap<>();
            exchange.getRequestHeaders().forEach((key, values) ->
                    headers.put(key.toLowerCase(Locale.ROOT), List.copyOf(values)));
            requests.add(new RecordedRequest(exchange.getRequestMethod(), rawPathAndQuery, headers, body));

            StubResponse current = response;
            Duration wait = delay;
            if (!wait.isZero()) {
                try {
                    Thread.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            current.headers().forEach((key, value) -> exchange.getResponseHeaders().set(key, value));
            current.setCookies().forEach(cookie -> exchange.getResponseHeaders().add("Set-Cookie", cookie));
            byte[] bytes = current.body();
            // A HEAD response carries the headers only.
            boolean noBody = bytes.length == 0 || "HEAD".equals(exchange.getRequestMethod());
            exchange.sendResponseHeaders(current.status(), noBody ? -1 : bytes.length);
            if (!noBody) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        }
    }

    private record StubResponse(int status, Map<String, String> headers, List<String> setCookies, byte[] body) {
    }

    /** One request as the upstream saw it. Header names are lower-cased. */
    public record RecordedRequest(String method, String rawPathAndQuery, Map<String, List<String>> headers,
                                  byte[] rawBody) {

        /** The body decoded as UTF-8. */
        public String body() {
            return new String(rawBody, StandardCharsets.UTF_8);
        }

        /** All values of {@code name}, comma-joined; null when absent. */
        public String header(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return values == null ? null : String.join(", ", new ArrayList<>(values));
        }
    }
}
