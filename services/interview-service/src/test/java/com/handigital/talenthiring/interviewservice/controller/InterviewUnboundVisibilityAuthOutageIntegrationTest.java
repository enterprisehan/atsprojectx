package com.handigital.talenthiring.interviewservice.controller;

import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F4 with the real AuthServiceClient and its real timeouts, against a local stub
 * that really hangs, really fails, and finally really refuses the connection. In
 * every case unbound rows stay hidden and rows with a stored user ID stay visible.
 */
@SpringBootTest(properties = {
        "test-support.downstream-stubs=true",
        "application-service.base-url=http://127.0.0.1:${test.outage.auth-port}",
        "candidate-service.base-url=http://127.0.0.1:${test.outage.auth-port}",
        "auth-service.base-url=http://127.0.0.1:${test.outage.auth-port}",
        "auth-service.read-timeout=300ms"
})
@AutoConfigureMockMvc
@DirtiesContext
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class InterviewUnboundVisibilityAuthOutageIntegrationTest {

    private static final String BASE = "/api/v1/interviews";
    private static final String TENANT = "tenant-a";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime START = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);
    private static final int CALLER = 55;
    private static final String EMAIL = "late@example.com";

    private enum Mode { HANG, ERROR, DROP }

    private static volatile Mode mode = Mode.HANG;
    private static final CountDownLatch RELEASE = new CountDownLatch(1);
    private static final HttpServer STUB = startStub();

    private static HttpServer startStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/", exchange -> {
                try {
                    switch (mode) {
                        case HANG -> {
                            RELEASE.await(30, TimeUnit.SECONDS);
                            exchange.sendResponseHeaders(200, -1);
                        }
                        case ERROR -> exchange.sendResponseHeaders(500, -1);
                        case DROP -> { /* closed below with no response at all */ }
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            server.start();
            System.setProperty("test.outage.auth-port", String.valueOf(server.getAddress().getPort()));
            return server;
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @AfterAll
    static void stopStub() {
        RELEASE.countDown();
        STUB.stop(0);
        System.clearProperty("test.outage.auth-port");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Interview unbound;
    private Interview bound;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("delete from interview_feedback");
        jdbcTemplate.execute("delete from interview_attendees");
        jdbcTemplate.execute("delete from interview_outbox");
        jdbcTemplate.execute("delete from interviews");
        unbound = save(EMAIL, null);
        bound = save("other@example.com", CALLER);
    }

    private Interview save(String email, Integer userId) {
        Interview interview = new Interview(TENANT, UUID.randomUUID(), 501, UUID.randomUUID(), 9,
                "Backend Engineer", "Technical", InterviewMode.ONLINE, START, START.plusHours(1));
        interview.addAttendee(email, userId);
        return interviewRepository.save(interview);
    }

    private static String caller() {
        return TestJwtIssuer.accessToken(CALLER, EMAIL, "RECRUITER", TENANT,
                Set.of("interview.feedback", "candidate.view"));
    }

    private void assertFailsClosed() throws Exception {
        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + caller()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains(bound.getId().toString())));

        mockMvc.perform(get(BASE + "/" + unbound.getId()).header("Authorization", "Bearer " + caller()))
                .andExpect(status().isServiceUnavailable());
        mockMvc.perform(get(BASE + "/" + unbound.getId() + "/feedback").header("Authorization", "Bearer " + caller()))
                .andExpect(status().isServiceUnavailable());

        mockMvc.perform(get(BASE + "/" + bound.getId()).header("Authorization", "Bearer " + caller()))
                .andExpect(status().isOk());
    }

    @Test
    @Order(1)
    void hungAuthService_failsClosedWithinTheTimeout() throws Exception {
        mode = Mode.HANG;

        long start = System.nanoTime();
        assertFailsClosed();

        // Three auth calls at the 300 ms read timeout, far short of the stub's 30 s hang.
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
    }

    @Test
    @Order(2)
    void authServiceError_failsClosed() throws Exception {
        mode = Mode.ERROR;

        assertFailsClosed();
    }

    @Test
    @Order(3)
    void droppedConnection_failsClosed() throws Exception {
        mode = Mode.DROP;

        assertFailsClosed();
    }

    @Test
    @Order(4)
    void refusedConnection_failsClosed() throws Exception {
        STUB.stop(0);

        assertFailsClosed();
    }
}
