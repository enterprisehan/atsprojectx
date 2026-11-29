package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Identity lookups hold nothing between calls: one tenant's answer can never be
 * another tenant's, and a failed lookup can never fall back on an earlier one.
 */
class AuthServiceClientTenantIsolationTest {

    private static final String BASE_URL = "http://auth-service";
    private static final String OPTIONS = BASE_URL + "/api/v1/users/attendee-options";
    private static final String ME = BASE_URL + "/api/v1/users/me";
    private static final String TENANT_A_TOKEN = "Bearer tenant-a-caller";
    private static final String TENANT_B_TOKEN = "Bearer tenant-b-caller";

    private MockRestServiceServer server;
    private AuthServiceClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new AuthServiceClient(builder.build());
    }

    /** Same shape as auth-service's UserOptionsResponse; AuthServiceAttendeeOptionsContractTest pins it. */
    private static String options(String... entries) {
        return "{\"options\":[" + String.join(",", entries) + "],\"matchedDepartment\":true}";
    }

    private static String user(int id, String email, boolean active) {
        return "{\"id\":%d,\"name\":\"N\",\"username\":\"u%d\",\"email\":\"%s\",\"active\":%b,\"department\":null}"
                .formatted(id, id, email, active);
    }

    private void respondOptions(String token, String body) {
        server.expect(requestTo(OPTIONS))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", token))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    @Test
    void anotherTenantsEmail_doesNotResolve_afterThatTenantWasLoaded() {
        respondOptions(TENANT_A_TOKEN, options(user(101, "alice@a.com", true)));
        respondOptions(TENANT_B_TOKEN, options(user(202, "bob@b.com", true)));

        AttendeeDirectory tenantA = client.resolveAttendeeUserIds(TENANT_A_TOKEN);
        AttendeeDirectory tenantB = client.resolveAttendeeUserIds(TENANT_B_TOKEN);

        assertEquals(101, tenantA.userIdFor("alice@a.com"));
        assertNull(tenantB.userIdFor("alice@a.com"), "tenant A's account must not resolve for tenant B");
        assertEquals(202, tenantB.userIdFor("bob@b.com"));
        assertNull(tenantA.userIdFor("bob@b.com"));
    }

    @Test
    void sameEmailInTwoTenants_resolvesToEachTenantsOwnAccount() {
        respondOptions(TENANT_A_TOKEN, options(user(101, "shared@x.com", true)));
        respondOptions(TENANT_B_TOKEN, options(user(202, "shared@x.com", true)));

        assertEquals(101, client.resolveAttendeeUserIds(TENANT_A_TOKEN).userIdFor("shared@x.com"));
        assertEquals(202, client.resolveAttendeeUserIds(TENANT_B_TOKEN).userIdFor("shared@x.com"));
    }

    @Test
    void concurrentLookups_neverCrossTenants() throws Exception {
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.setExecutor(Executors.newCachedThreadPool());
        stub.createContext("/api/v1/users/attendee-options", exchange -> {
            boolean tenantA = TENANT_A_TOKEN.equals(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = options(user(tenantA ? 101 : 202, "shared@x.com", true)).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            AuthServiceClient real = new AuthServiceClient(RestClient.builder()
                    .baseUrl("http://127.0.0.1:" + stub.getAddress().getPort()).build());
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 64; i++) {
                boolean tenantA = i % 2 == 0;
                results.add(pool.submit(() -> {
                    start.await();
                    Integer id = real.resolveAttendeeUserIds(tenantA ? TENANT_A_TOKEN : TENANT_B_TOKEN)
                            .userIdFor("shared@x.com");
                    return Integer.valueOf(tenantA ? 101 : 202).equals(id);
                }));
            }
            start.countDown();
            for (Future<Boolean> result : results) {
                assertTrue(result.get(), "a caller received another tenant's account");
            }
        } finally {
            pool.shutdownNow();
            stub.stop(0);
        }
    }

    @Test
    void emailsAreNormalized_andInactiveAccountsAreSkipped() {
        respondOptions(TENANT_A_TOKEN, options(
                user(101, "  Alice@A.com ", true),
                user(102, "gone@a.com", false),
                "{\"id\":103,\"email\":\"unknown-state@a.com\",\"active\":null}"));

        AttendeeDirectory directory = client.resolveAttendeeUserIds(TENANT_A_TOKEN);

        assertTrue(directory.available());
        assertEquals(101, directory.userIdFor("ALICE@a.com "));
        assertNull(directory.userIdFor("gone@a.com"));
        assertNull(directory.userIdFor("unknown-state@a.com"));
    }

    @Test
    void twoActiveAccountsWithOneEmail_areAmbiguous_andResolveToNobody() {
        respondOptions(TENANT_A_TOKEN, options(user(101, "Bob@x.com", true), user(102, "bob@x.com", true)));

        AttendeeDirectory directory = client.resolveAttendeeUserIds(TENANT_A_TOKEN);

        assertTrue(directory.isAmbiguous("BOB@x.com"));
        assertNull(directory.userIdFor("bob@x.com"));
    }

    @Test
    void anInactiveDuplicate_isNotAmbiguous() {
        respondOptions(TENANT_A_TOKEN, options(user(101, "bob@x.com", false), user(102, "bob@x.com", true)));

        AttendeeDirectory directory = client.resolveAttendeeUserIds(TENANT_A_TOKEN);

        assertFalse(directory.isAmbiguous("bob@x.com"));
        assertEquals(102, directory.userIdFor("bob@x.com"));
    }

    @Test
    void theSameAccountListedTwice_isNotAmbiguous() {
        respondOptions(TENANT_A_TOKEN, options(user(101, "bob@x.com", true), user(101, "BOB@x.com", true)));

        AttendeeDirectory directory = client.resolveAttendeeUserIds(TENANT_A_TOKEN);

        assertFalse(directory.isAmbiguous("bob@x.com"));
        assertEquals(101, directory.userIdFor("bob@x.com"));
    }

    @Test
    void aFailedLookup_isUnavailable_andNeverReturnsAnEarlierAnswer() {
        respondOptions(TENANT_A_TOKEN, options(user(101, "alice@a.com", true)));
        server.expect(requestTo(OPTIONS)).andRespond(withServerError());
        server.expect(requestTo(OPTIONS)).andRespond(withException(new IOException("refused")));

        assertEquals(101, client.resolveAttendeeUserIds(TENANT_A_TOKEN).userIdFor("alice@a.com"));

        for (int attempt = 0; attempt < 2; attempt++) {
            AttendeeDirectory directory = client.resolveAttendeeUserIds(TENANT_A_TOKEN);
            assertFalse(directory.available());
            assertNull(directory.userIdFor("alice@a.com"));
        }
    }

    @Test
    void aResponseWithoutOptions_isUnavailable() {
        server.expect(requestTo(OPTIONS)).andRespond(withSuccess(
                "{\"users\":[" + user(101, "alice@a.com", true) + "]}", MediaType.APPLICATION_JSON));

        assertFalse(client.resolveAttendeeUserIds(TENANT_A_TOKEN).available());
    }

    @Test
    void noToken_isUnavailable_withoutCallingAuthService() {
        assertFalse(client.resolveAttendeeUserIds(null).available());
        assertFalse(client.resolveAttendeeUserIds("  ").available());
        server.verify();
    }

    @Test
    void resolveEmail_keepsNothing_soAFailureGivesNoEmail() {
        server.expect(requestTo(ME))
                .andExpect(header("Authorization", TENANT_A_TOKEN))
                .andRespond(withSuccess("{\"user\":{\"email\":\" Alice@A.com \"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(ME)).andRespond(withServerError());

        assertEquals("alice@a.com", client.resolveEmail(101, TENANT_A_TOKEN));
        assertNull(client.resolveEmail(101, TENANT_A_TOKEN), "a failed lookup must not reuse the earlier email");
    }

    @Test
    void resolveEmail_doesNotFeedTheAttendeeDirectory() {
        server.expect(requestTo(ME)).andRespond(withSuccess("{\"user\":{\"email\":\"alice@a.com\"}}",
                MediaType.APPLICATION_JSON));
        respondOptions(TENANT_B_TOKEN, options());

        client.resolveEmail(101, TENANT_A_TOKEN);

        assertNull(client.resolveAttendeeUserIds(TENANT_B_TOKEN).userIdFor("alice@a.com"));
    }
}
