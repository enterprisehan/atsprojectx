package com.handigital.talenthiring.apigateway.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * A stand-in for discovery-server's registry API on 127.0.0.1, for tests that
 * run the gateway's real Eureka client. It records every request and answers
 * like the secured server does for the registry-reader account: 401 with its
 * JSON error body unless the expected Basic credentials are sent, the current
 * registry ({@link #registry}, empty at first) for a GET, and 403 for anything
 * else (the reader may not write). Never logs a header.
 *
 * <p>Registry entries are written as given, so a test can serve poisoned ones
 * (foreign hosts, odd host spellings, secure ports, instances that are not UP).
 */
public final class EurekaStub implements AutoCloseable {

    public record Request(String method, String path, String authorization, int status) {
    }

    /** One registry entry, as discovery-server would list it. */
    public record Instance(String app, String instanceId, String hostName, int port, boolean secure, String status,
                           String vipAddress) {

        /** An UP, plain-http instance of {@code serviceId}, registered as the services register. */
        public static Instance up(String serviceId, String hostName, int port) {
            return new Instance(serviceId.toUpperCase(Locale.ROOT), serviceId + ":" + hostName + ":" + port,
                    hostName, port, false, "UP", serviceId);
        }

        public Instance withHostName(String value) {
            return new Instance(app, instanceId + "-h", value, port, secure, status, vipAddress);
        }

        public Instance withPort(int value) {
            return new Instance(app, instanceId + "-p" + value, hostName, value, secure, status, vipAddress);
        }

        public Instance withStatus(String value) {
            return new Instance(app, instanceId + "-" + value, hostName, port, secure, value, vipAddress);
        }

        public Instance asSecure() {
            return new Instance(app, instanceId + "-s", hostName, port, true, status, vipAddress);
        }

        /** Registered under another application name, but listed for {@code vipAddress} lookups. */
        public Instance asApp(String value) {
            return new Instance(value, instanceId + "-as-" + value, hostName, port, secure, status, vipAddress);
        }
    }

    /** The registry entries and their generation, swapped together so one answer never mixes two. */
    private record Snapshot(long generation, List<Instance> instances) {
    }

    /** Application of the generation marker that {@link #markGenerations()} adds to every answer. */
    public static final String GENERATION_APP = "EUREKA-STUB-GENERATION";

    private final HttpServer server;
    private final String expectedAuthorization;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private volatile boolean rejectAll;
    private volatile boolean markGenerations;
    private volatile Snapshot registry = new Snapshot(0, List.of());

    private EurekaStub(String username, String password) throws IOException {
        this.expectedAuthorization = basic(username, password);
        this.server = HttpServer.create(new InetSocketAddress(LoopbackUrls.LOOPBACK_HOST, 0), 0);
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

    /** The registry zone URL, as the gateway is configured with it: no credentials. */
    public String zoneUrl() {
        return "http://" + LoopbackUrls.LOOPBACK_HOST + ":" + port() + "/eureka/";
    }

    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** From now on GET answers list exactly these entries; returns their generation (1, 2, ...). */
    public synchronized long registry(List<Instance> instances) {
        Snapshot next = new Snapshot(registry.generation() + 1, List.copyOf(instances));
        this.registry = next;
        return next.generation();
    }

    /**
     * From now on every GET answer also lists one {@link #GENERATION_APP} instance whose ID
     * names the registry's generation ({@link #generationInstanceId}), so a test can read from
     * the client which registry it has applied. The marker is UP but no route's service ID.
     */
    public EurekaStub markGenerations() {
        this.markGenerations = true;
        return this;
    }

    public static String generationInstanceId(long generation) {
        return "eureka-stub-generation-" + generation;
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

    /** Waits for the next registry fetch answered after this call with {@code status}. */
    public void awaitNextFetch(int status, Duration timeout) throws InterruptedException {
        // By position: repeated fetches are equal records, so indexOf would find the first.
        int seen = requests.size();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            List<Request> since = List.copyOf(requests).subList(seen, requests.size());
            if (since.stream().anyMatch(r -> "GET".equals(r.method()) && r.status() == status)) {
                return;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("No registry fetch answered " + status + " within " + timeout);
    }

    /** Waits for the next successful registry fetch answered after this call. */
    public void awaitNextFetch(Duration timeout) throws InterruptedException {
        awaitNextFetch(200, timeout);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            in.readAllBytes();
        }
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        String method = exchange.getRequestMethod();
        int status;
        byte[] response;
        if (rejectAll || !expectedAuthorization.equals(authorization)) {
            status = 401;
            response = "{\"status\":401,\"error\":\"AUTH_ERROR\"}".getBytes(StandardCharsets.UTF_8);
        } else if ("GET".equals(method)) {
            status = 200;
            Snapshot current = registry;
            List<Instance> listed = new ArrayList<>(current.instances());
            if (markGenerations) {
                listed.add(new Instance(GENERATION_APP, generationInstanceId(current.generation()),
                        LoopbackUrls.LOOPBACK_HOST, 9, false, "UP", "eureka-stub-generation"));
            }
            response = applicationsJson(listed).getBytes(StandardCharsets.UTF_8);
        } else {
            status = 403;
            response = "{\"status\":403,\"error\":\"PERMISSION_DENIED\"}".getBytes(StandardCharsets.UTF_8);
        }
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, response.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(response);
        }
        exchange.close();
        // Recorded once answered, so a waiting test sees a fetch only after the client has it.
        requests.add(new Request(method, exchange.getRequestURI().getPath(), authorization, status));
    }

    /** The registry in discovery-server's JSON format, grouped by application. */
    static String applicationsJson(List<Instance> instances) {
        Map<String, List<Instance>> byApp = new LinkedHashMap<>();
        instances.forEach(instance -> byApp.computeIfAbsent(instance.app(), app -> new ArrayList<>()).add(instance));
        String apps = byApp.entrySet().stream()
                .map(app -> "{\"name\":" + quote(app.getKey()) + ",\"instance\":["
                        + app.getValue().stream().map(EurekaStub::instanceJson).collect(Collectors.joining(","))
                        + "]}")
                .collect(Collectors.joining(","));
        return "{\"applications\":{\"versions__delta\":\"1\",\"apps__hashcode\":\"\",\"application\":[" + apps + "]}}";
    }

    private static String instanceJson(Instance instance) {
        return "{\"instanceId\":" + quote(instance.instanceId())
                + ",\"hostName\":" + quote(instance.hostName())
                + ",\"app\":" + quote(instance.app())
                + ",\"ipAddr\":\"127.0.0.1\""
                + ",\"status\":" + quote(instance.status())
                + ",\"overriddenStatus\":\"UNKNOWN\""
                + ",\"port\":{\"$\":" + instance.port() + ",\"@enabled\":\"" + !instance.secure() + "\"}"
                + ",\"securePort\":{\"$\":" + instance.port() + ",\"@enabled\":\"" + instance.secure() + "\"}"
                + ",\"countryId\":1"
                + ",\"dataCenterInfo\":{\"@class\":\"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo\","
                + "\"name\":\"MyOwn\"}"
                + ",\"metadata\":{}"
                + ",\"vipAddress\":" + quote(instance.vipAddress())
                + ",\"secureVipAddress\":" + quote(instance.vipAddress())
                + ",\"isCoordinatingDiscoveryServer\":\"false\""
                + ",\"actionType\":\"ADDED\"}";
    }

    private static String quote(String value) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < 0x20) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
