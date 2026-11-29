package com.handigital.talenthiring.notificationservice.security;

import com.handigital.talenthiring.notificationservice.config.OfferServiceKeyConfig.OfferServiceVerificationKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * With no Offer Service public key configured — the default, since
 * Notification Service bundles none — the internal boundary is closed: even a
 * perfectly formed service token is rejected. The property is blanked
 * explicitly so a developer's OFFER_SERVICE_JWT_PUBLIC_KEY cannot open it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "offer-service.jwt.public-key=")
class InternalBoundaryClosedWithoutKeyTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OfferServiceVerificationKey verificationKey;

    @Test
    void noKeyIsLoaded() {
        assertNull(verificationKey.key());
    }

    @Test
    void anyServiceTokenIs401_whenNoOfferServiceKeyIsConfigured() throws Exception {
        String token = sign(validClaims(UUID.randomUUID()), rsa(2048).getPrivate());

        mockMvc.perform(post(SecurityConfig.NOTIFICATIONS_PATH)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void healthStaysPublic_whenTheBoundaryIsClosed() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
