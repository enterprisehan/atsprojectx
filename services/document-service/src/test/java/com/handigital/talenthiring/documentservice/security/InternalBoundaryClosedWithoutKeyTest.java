package com.handigital.talenthiring.documentservice.security;

import com.handigital.talenthiring.documentservice.repository.DocumentMetadataRepository;
import com.handigital.talenthiring.documentservice.testsupport.ResumeSamples;
import com.handigital.talenthiring.documentservice.testsupport.ServiceTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * With no Application Service public key configured (the application.yaml
 * default), the context still starts and the /internal/** boundary is CLOSED:
 * even a correctly shaped, correctly scoped token is refused, and nothing is
 * stored. There is no bundled fallback key to fall back to.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "application-service.service-token.public-key=")
class InternalBoundaryClosedWithoutKeyTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private DocumentMetadataRepository repository;

    @Test
    void noConfiguredKey_refusesEveryServiceToken() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String token = ServiceTokens.builder(ServiceTokens.rsa().getPrivate(), "closed-tenant", applicationId).build();

        mockMvc.perform(post("/internal/v1/applications/{id}/resume", applicationId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"cv.pdf\",\"data\":\""
                                + ResumeSamples.base64(ResumeSamples.pdf("x")) + "\"}"))
                .andExpect(status().isUnauthorized());

        assertThat(repository.findAllByTenantIdAndOwnerTypeAndOwnerId(
                "closed-tenant", "APPLICATION", applicationId.toString())).isEmpty();
    }
}
