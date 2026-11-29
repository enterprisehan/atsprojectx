package com.handigital.talenthiring.offerservice.config;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClientImpl;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClientImpl;
import com.handigital.talenthiring.offerservice.client.JobServiceClientImpl;
import com.handigital.talenthiring.offerservice.exception.ExternalServiceUnavailableException;
import com.handigital.talenthiring.offerservice.security.CurrentRequestTokenResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.web.client.ResourceAccessException;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Uses the real RestClient factory from ExternalServiceClientConfig (same
 * request factory and timeouts as production), pointed at sockets inside this
 * JVM — never at a real downstream service.
 */
class ExternalServiceTimeoutTest {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration READ_TIMEOUT = Duration.ofMillis(300);
    private static final CurrentRequestTokenResolver NO_CALLER = new CurrentRequestTokenResolver();

    @Test
    void stalledDownstream_hitsReadTimeout_andMapsToServiceUnavailable() throws Exception {
        // The OS completes the TCP handshake into the backlog, but nothing ever
        // reads the request or writes a response — a hung dependency.
        try (ServerSocket stalled = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            String baseUrl = "http://127.0.0.1:" + stalled.getLocalPort();

            ExternalServiceUnavailableException exception = assertFailsFast(() ->
                    new ApplicationServiceClientImpl(restClient(baseUrl), NO_CALLER)
                            .getApplication(UUID.randomUUID(), "tenant-a"));

            assertInstanceOf(ResourceAccessException.class, exception.getCause());
            assertInstanceOf(SocketTimeoutException.class, exception.getCause().getCause());

            assertFailsFast(() -> new CandidateServiceClientImpl(restClient(baseUrl), NO_CALLER)
                    .getCandidate(501, "tenant-a"));
            assertFailsFast(() -> new JobServiceClientImpl(restClient(baseUrl), NO_CALLER)
                    .getJob(UUID.randomUUID(), "tenant-a"));
        }
    }

    @Test
    void refusedConnection_mapsToServiceUnavailable() {
        // Port 9 (discard) — the same unreachable address TestDatabaseIsolation uses.
        ExternalServiceUnavailableException exception = assertFailsFast(() ->
                new ApplicationServiceClientImpl(restClient("http://127.0.0.1:9"), NO_CALLER)
                        .getApplication(UUID.randomUUID(), "tenant-a"));

        assertInstanceOf(ResourceAccessException.class, exception.getCause());
        assertEquals("application-service", exception.getServiceName());
    }

    private static org.springframework.web.client.RestClient restClient(String baseUrl) {
        return ExternalServiceClientConfig.restClient(baseUrl, CONNECT_TIMEOUT, READ_TIMEOUT);
    }

    private static ExternalServiceUnavailableException assertFailsFast(Executable call) {
        long started = System.nanoTime();
        ExternalServiceUnavailableException exception =
                assertThrows(ExternalServiceUnavailableException.class, call);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        // Generous bound: connect timeout (plus Windows' refused-connection retries) — never a hang.
        assertTrue(elapsed.compareTo(Duration.ofSeconds(5)) < 0, "Call took " + elapsed);
        return exception;
    }
}
