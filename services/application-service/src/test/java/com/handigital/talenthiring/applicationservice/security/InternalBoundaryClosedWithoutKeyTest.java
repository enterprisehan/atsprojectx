package com.handigital.talenthiring.applicationservice.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * With no Offer Service public key configured (the default — no key is
 * bundled yet), the internal boundary is closed: even a perfectly formed
 * service token is rejected.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InternalBoundaryClosedWithoutKeyTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void anyServiceTokenIs401_whenNoOfferServiceKeyIsConfigured() throws Exception {
        UUID applicationId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        PrivateKey anyKey = generator.generateKeyPair().getPrivate();
        Instant now = Instant.now();
        String token = Jwts.builder()
                .issuer("offer-service").audience().add("application-service").and().subject("offer-service")
                .claim("type", "service").claim("scope", "application.offer-outcome:write")
                .claim("tenantId", "tenant-a").claim("applicationId", applicationId.toString())
                .claim("eventId", eventId.toString())
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(60)))
                .signWith(anyKey, Jwts.SIG.RS256).compact();

        mockMvc.perform(post("/internal/v1/applications/" + applicationId + "/offer-outcome")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }
}
