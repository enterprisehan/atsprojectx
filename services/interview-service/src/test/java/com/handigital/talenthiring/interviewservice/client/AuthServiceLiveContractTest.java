package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real AuthServiceClient against a really running auth-service. Skipped unless
 * auth.contract.base-url is set, and refuses anything but a loopback address:
 * <ol>
 *   <li>start a throwaway Postgres, and a throwaway auth-service against it with its
 *       bundled dev keys, so it accepts this module's test tokens;</li>
 *   <li>load contracts/auth-live-contract-seed.sql into that database;</li>
 *   <li>run ./mvnw test -Dtest=AuthServiceLiveContractTest -Dauth.contract.base-url=http://127.0.0.1:PORT</li>
 * </ol>
 * Never point this at a shared or production environment.
 */
@EnabledIfSystemProperty(named = "auth.contract.base-url", matches = ".+")
class AuthServiceLiveContractTest {

    private static final String TENANT_A = "live-tenant-a";
    private static final String TENANT_B = "live-tenant-b";

    private AuthServiceClient client;
    private String tenantACaller;
    private String tenantBCaller;

    @BeforeEach
    void setUp() {
        String baseUrl = System.getProperty("auth.contract.base-url");
        String host = URI.create(baseUrl).getHost();
        assertTrue("127.0.0.1".equals(host) || "localhost".equals(host), "only a local throwaway auth-service");
        client = new AuthServiceClient(RestClient.builder().baseUrl(baseUrl).build());
        tenantACaller = "Bearer " + TestJwtIssuer.accessToken(9001, "live.caller.a", "RECRUITER", TENANT_A, Set.of());
        tenantBCaller = "Bearer " + TestJwtIssuer.accessToken(9101, "live.caller.b", "RECRUITER", TENANT_B, Set.of());
    }

    @Test
    void realEndpoint_resolvesTheCallersOwnTenant_normalizedAndActiveOnly() {
        AttendeeDirectory directory = client.resolveAttendeeUserIds(tenantACaller);

        assertTrue(directory.available(), "the real response must parse");
        assertEquals(9002, directory.userIdFor("alice@live.test"));
        assertNull(directory.userIdFor("gone@live.test"), "inactive");
        assertNull(directory.userIdFor("candidate@live.test"), "candidates are not attendee options");
    }

    @Test
    void realEndpoint_neverCrossesTenants() {
        AttendeeDirectory tenantA = client.resolveAttendeeUserIds(tenantACaller);
        AttendeeDirectory tenantB = client.resolveAttendeeUserIds(tenantBCaller);

        assertEquals(9003, tenantA.userIdFor("shared@live.test"));
        assertEquals(9102, tenantB.userIdFor("shared@live.test"));
        assertNull(tenantB.userIdFor("alice@live.test"));
        assertNull(tenantB.userIdFor("twin@live.test"));
    }

    @Test
    void realEndpoint_reportsCaseVariantDuplicatesAsAmbiguous() {
        AttendeeDirectory tenantA = client.resolveAttendeeUserIds(tenantACaller);

        assertTrue(tenantA.isAmbiguous("twin@live.test"));
        assertNull(tenantA.userIdFor("twin@live.test"));
        assertFalse(tenantA.isAmbiguous("alice@live.test"));
    }

    @Test
    void realEndpoint_refusingAnInvalidToken_isUnavailable() {
        assertFalse(client.resolveAttendeeUserIds("Bearer not-a-real-token").available());
    }
}
