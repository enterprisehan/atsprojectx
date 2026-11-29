package com.handigital.talenthiring.interviewservice.security;

import com.handigital.talenthiring.interviewservice.config.ServiceTokenKeyConfig;
import com.handigital.talenthiring.interviewservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceTokenIssuerTest {

    private static ServiceTokenIssuer issuer(Duration lifetime) {
        return new ServiceTokenIssuer(new ServiceTokenSigningKey(OutboxTestKeys.KEYS.getPrivate()), "key-1", lifetime);
    }

    @Test
    void aTokenIsBoundToOneTenantApplicationAndEvent_andLivesAtMost60Seconds() {
        UUID applicationId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        Claims claims = Jwts.parser().verifyWith(OutboxTestKeys.KEYS.getPublic()).build()
                .parseSignedClaims(issuer(Duration.ofSeconds(60)).issuePanelOutcomeToken("tenant-a", applicationId, eventId))
                .getPayload();

        assertEquals("interview-service", claims.getIssuer());
        assertEquals("interview-service", claims.getSubject());
        assertThat(claims.getAudience()).containsExactly("application-service");
        assertEquals("service", claims.get("type"));
        assertEquals("application.interview-panel-outcome:write", claims.get("scope"));
        assertEquals("tenant-a", claims.get("tenantId"));
        assertEquals(applicationId.toString(), claims.get("applicationId"));
        assertEquals(eventId.toString(), claims.get("eventId"));
        assertNotNull(claims.getId());
        assertThat(Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant()))
                .isLessThanOrEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void aLifetimeOver60Seconds_isRefused() {
        assertThrows(IllegalStateException.class, () -> issuer(Duration.ofSeconds(61)));
    }

    @Test
    void withoutAKey_itCannotSign() {
        ServiceTokenIssuer noKey = new ServiceTokenIssuer(new ServiceTokenSigningKey(null), "key-1", Duration.ofSeconds(60));

        assertFalse(noKey.canSign());
        assertThrows(IllegalStateException.class,
                () -> noKey.issuePanelOutcomeToken("tenant-a", UUID.randomUUID(), UUID.randomUUID()));
    }

    @Test
    void noKeyUnderAProductionProfile_failsStartup() {
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("production");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new ServiceTokenKeyConfig().serviceTokenSigningKey("", production));

        assertThat(refused.getMessage()).contains("INTERVIEW_SERVICE_JWT_PRIVATE_KEY");
    }

    @Test
    void noKeyOutsideProduction_leavesTheKeyAbsent() throws Exception {
        assertNull(new ServiceTokenKeyConfig().serviceTokenSigningKey("", new MockEnvironment()).key());
    }

    @Test
    void aConfiguredKey_isUsed_andNeverPrinted() throws Exception {
        ServiceTokenSigningKey key = new ServiceTokenKeyConfig()
                .serviceTokenSigningKey(OutboxTestKeys.privatePem(), new MockEnvironment());

        assertTrue(new ServiceTokenIssuer(key, "key-1", Duration.ofSeconds(60)).canSign());
        assertEquals("ServiceTokenSigningKey[RSA, redacted]", key.toString());
    }

    @Test
    void aMissingKeyFile_failsStartup() {
        assertThrows(IllegalStateException.class,
                () -> new ServiceTokenKeyConfig().serviceTokenSigningKey("/no/such/key.pem", new MockEnvironment()));
    }
}
