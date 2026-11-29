package com.handigital.talenthiring.interviewservice.testsupport;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A loopback application-service: answers from a queue and records every request it receives. */
public final class PanelOutcomeStub {

    public record Recorded(String path, String authorization, String correlationId, String body) {
    }

    public record Answer(int status, String body) {
    }

    private static final Pattern EVENT_ID = Pattern.compile("\"eventId\"\\s*:\\s*\"([0-9a-f-]{36})\"");
    private static final Pattern APPLICATION_ID = Pattern.compile("\"applicationId\"\\s*:\\s*\"([0-9a-f-]{36})\"");

    private final HttpServer server;
    private final Deque<Function<Recorded, Answer>> answers = new ArrayDeque<>();
    private final List<Recorded> requests = new ArrayList<>();

    public PanelOutcomeStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
        server.createContext("/", exchange -> {
            Recorded recorded = new Recorded(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("X-Correlation-Id"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Answer answer;
            synchronized (this) {
                requests.add(recorded);
                Function<Recorded, Answer> next = answers.poll();
                answer = next == null ? new Answer(503, "{}") : next.apply(recorded);
            }
            byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(answer.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public synchronized void reset() {
        answers.clear();
        requests.clear();
    }

    public synchronized void thenAnswer(int status, String body) {
        answers.add(recorded -> new Answer(status, body));
    }

    /** 200, applied, naming the event and application in the request it answers. */
    public synchronized void thenApplied() {
        answers.add(recorded -> new Answer(200, ack(recorded, true, false, true)));
    }

    /** 200, already there by some other route. */
    public synchronized void thenSatisfiedOtherwise() {
        answers.add(recorded -> new Answer(200, ack(recorded, false, true, false)));
    }

    public synchronized List<Recorded> requests() {
        return List.copyOf(requests);
    }

    public static String ack(Recorded recorded, boolean applied, boolean alreadyApplied, boolean byThisEvent) {
        return ack(uuid(EVENT_ID, recorded.body()), uuid(APPLICATION_ID, recorded.body()), applied, alreadyApplied, byThisEvent);
    }

    public static String ack(String eventId, String applicationId, boolean applied, boolean alreadyApplied,
                             boolean byThisEvent) {
        return "{\"applied\":" + applied + ",\"alreadyApplied\":" + alreadyApplied
                + ",\"appliedByThisEvent\":" + byThisEvent + ",\"eventId\":\"" + eventId
                + "\",\"applicationId\":\"" + applicationId + "\",\"applicationStatus\":\"L1_FEEDBACK\"}";
    }

    private static String uuid(Pattern pattern, String body) {
        Matcher matcher = pattern.matcher(body);
        return matcher.find() ? matcher.group(1) : UUID.randomUUID().toString();
    }
}
