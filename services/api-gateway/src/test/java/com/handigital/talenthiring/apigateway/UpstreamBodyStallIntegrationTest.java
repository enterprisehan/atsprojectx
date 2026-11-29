package com.handigital.talenthiring.apigateway;

import com.handigital.talenthiring.apigateway.support.TestIsolation;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Documents what a client receives when the read timeout expires AFTER the
 * gateway has committed the response headers: the service sends 200, its headers
 * and a first 64 KiB of a 256 KiB body, then stalls.
 *
 * <p>The first chunk is larger than the servlet response buffer (8 KiB by
 * default) and {@code application/octet-stream} is not a streaming media type,
 * so the gateway's plain stream copy has committed the 200 and its headers to the
 * client before the stall. The read timeout (1 s here, a total deadline for the
 * exchange) then closes the upstream stream mid-body. The route's error handler
 * is not involved: the status cannot become a 504 at that point.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "spring.http.clients.read-timeout=1s")
@ExtendWith(OutputCaptureExtension.class)
class UpstreamBodyStallIntegrationTest {

    private static final int FIRST_CHUNK = 64 * 1024;
    private static final int DECLARED_LENGTH = 256 * 1024;
    /** Upper bound so a regression cannot hang the build; not a timing assertion. */
    private static final long SAFETY_CAP_SECONDS = 30;

    /** Holds the stub in its stall until the test class is done. */
    private static final CountDownLatch RELEASE_STALL = new CountDownLatch(1);
    private static final ExecutorService STUB_THREADS = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "stalling-upstream");
        thread.setDaemon(true);
        return thread;
    });
    private static final HttpServer STALLING_UPSTREAM = startStallingUpstream();

    @LocalServerPort
    int gatewayPort;

    @DynamicPropertySource
    static void upstreams(DynamicPropertyRegistry registry) {
        registry.add(TestIsolation.DOWNSTREAM_STUBS_PROPERTY, () -> "true");
        String url = "http://127.0.0.1:" + STALLING_UPSTREAM.getAddress().getPort();
        for (String service : new String[] {"auth", "job", "candidate", "application", "document", "interview", "offer", "ai", "audit", "legacy"}) {
            registry.add("gateway.services." + service, () -> url);
        }
    }

    @AfterAll
    static void stopStallingUpstream() {
        RELEASE_STALL.countDown();
        STALLING_UPSTREAM.stop(0);
        STUB_THREADS.shutdownNow();
    }

    @Test
    void bodyIsTruncatedAfterCommittedHeadersAndTheRouteErrorHandlerIsNotInvoked(CapturedOutput output,
                                                                               TestReporter reporter)
            throws Exception {
        ExecutorService reader = Executors.newSingleThreadExecutor();
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<InputStream> response = client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + gatewayPort + "/api/v1/candidates/12/resume"))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());

            // The upstream's status and headers reached the client: they were
            // committed before the stall, so no 504 can replace them.
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("X-Stub-Marker")).hasValue("stalling-upstream");
            assertThat(response.headers().firstValue("Content-Type")).hasValue("application/octet-stream");

            Future<BodyOutcome> outcome = reader.submit(() -> readToEnd(response.body()));
            BodyOutcome body = outcome.get(SAFETY_CAP_SECONDS, TimeUnit.SECONDS);
            // Recorded in the test report: a byte count and an exception class name, never body content.
            reporter.publishEntry("bytesReceived", String.valueOf(body.bytes().length));
            reporter.publishEntry("clientFailure", String.valueOf(body.failureType()));

            // Truncated: the client never receives more than the upstream sent
            // before stalling, let alone the full declared body.
            assertThat(body.bytes().length)
                    .as("bytes received; client-side failure: %s", body.failureType())
                    .isGreaterThan(0)
                    .isLessThanOrEqualTo(FIRST_CHUNK);
            // The upstream's Content-Length was forwarded with the committed
            // headers, so the client can tell the body ended early: reading fails
            // instead of looking like a complete, shorter file.
            assertThat(response.headers().firstValue("Content-Length")).hasValue(String.valueOf(DECLARED_LENGTH));
            assertThat(body.failureType()).isEqualTo(IOException.class.getName());
            // What did arrive is an untouched prefix of the upstream body — not a
            // gateway error document appended or substituted.
            assertThat(body.bytes()).isEqualTo(Arrays.copyOf(expectedBody(), body.bytes().length));
        } finally {
            reader.shutdownNow();
        }

        // The failure happened while streaming, outside the route's onError handler.
        assertThat(output.getAll()).doesNotContain("Upstream request failed");
    }

    /** Reads until end of stream or failure, recording which happened. */
    private static BodyOutcome readToEnd(InputStream in) {
        ByteArrayOutputStream received = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try (in) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                received.write(buffer, 0, read);
            }
            return new BodyOutcome(received.toByteArray(), null);
        } catch (IOException e) {
            return new BodyOutcome(received.toByteArray(), e.getClass().getName());
        }
    }

    private record BodyOutcome(byte[] bytes, String failureType) {
    }

    private static byte[] expectedBody() {
        byte[] body = new byte[DECLARED_LENGTH];
        for (int i = 0; i < body.length; i++) {
            body[i] = (byte) (i % 251);
        }
        return body;
    }

    private static HttpServer startStallingUpstream() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(STUB_THREADS);
            server.createContext("/", UpstreamBodyStallIntegrationTest::sendHeadersAndFirstChunkThenStall);
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sendHeadersAndFirstChunkThenStall(HttpExchange exchange) {
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
            exchange.getResponseHeaders().set("X-Stub-Marker", "stalling-upstream");
            exchange.sendResponseHeaders(200, DECLARED_LENGTH);
            OutputStream out = exchange.getResponseBody();
            byte[] body = expectedBody();
            out.write(body, 0, FIRST_CHUNK);
            out.flush();
            // Stall well past the gateway's 1 s read timeout; released at class end.
            RELEASE_STALL.await(SAFETY_CAP_SECONDS, TimeUnit.SECONDS);
            out.write(body, FIRST_CHUNK, DECLARED_LENGTH - FIRST_CHUNK);
        } catch (IOException e) {
            // Expected: the gateway closed the connection when its read timeout fired.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
