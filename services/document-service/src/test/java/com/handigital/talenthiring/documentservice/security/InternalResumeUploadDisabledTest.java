package com.handigital.talenthiring.documentservice.security;

import com.handigital.talenthiring.documentservice.repository.DocumentMetadataRepository;
import com.handigital.talenthiring.documentservice.testsupport.ResumeSamples;
import com.handigital.talenthiring.documentservice.testsupport.ServiceTokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F10: with a valid key configured but the feature switch at its default
 * (off), a correctly signed, correctly scoped, correctly bound token is still
 * denied and nothing is stored.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InternalResumeUploadDisabledTest {

    private static final KeyPair APPLICATION_KEYS = ServiceTokens.rsa();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("application-service.service-token.public-key",
                () -> ServiceTokens.pem(APPLICATION_KEYS.getPublic()));
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private DocumentMetadataRepository repository;

    @Test
    void validTokenIsDenied_whileTheFeatureIsOff() throws Exception {
        UUID applicationId = UUID.randomUUID();
        String token = ServiceTokens.builder(APPLICATION_KEYS.getPrivate(), "disabled-tenant", applicationId).build();

        mockMvc.perform(post("/internal/v1/applications/{id}/resume", applicationId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originalFilename\":\"cv.pdf\",\"data\":\""
                                + ResumeSamples.base64(ResumeSamples.pdf("x")) + "\"}"))
                .andExpect(status().isForbidden());

        assertThat(repository.findAllByTenantIdAndOwnerTypeAndOwnerId(
                "disabled-tenant", "APPLICATION", applicationId.toString())).isEmpty();
    }
}
