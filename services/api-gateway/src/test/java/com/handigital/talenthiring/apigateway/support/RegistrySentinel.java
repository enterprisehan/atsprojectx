package com.handigital.talenthiring.apigateway.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A stand-in for discovery-server that only records: every request to it is
 * kept (method and path) and answered 401, so a Eureka client that reached it
 * would get nothing. Used to prove the gateway sends no registry traffic.
 * Listens on 127.0.0.1 only.
 */
public final class RegistrySentinel {

    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    private RegistrySentinel() {
        try {
            server = HttpServer.create(new InetSocketAddress(LoopbackUrls.LOOPBACK_HOST, 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::handle);
        server.start();
    }

    public static RegistrySentinel start() {
        return new RegistrySentinel();
    }

    /** The registry zone URL, as a Eureka client would be configured with it. */
    public String zoneUrl() {
        return "http://" + LoopbackUrls.LOOPBACK_HOST + ":" + port() + "/eureka/";
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /** "METHOD /path" of every request received, in order. */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath());
        exchange.getRequestBody().readAllBytes();
        exchange.sendResponseHeaders(401, -1);
        exchange.close();
    }
}
