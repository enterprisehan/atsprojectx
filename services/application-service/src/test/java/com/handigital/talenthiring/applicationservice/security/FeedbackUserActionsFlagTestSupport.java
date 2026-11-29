package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.entity.Application;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Shared by the flag tests, which each need their own Spring context for the flag's value. */
abstract class FeedbackUserActionsFlagTestSupport extends InterviewPanelOutcomeTestSupport {

    static final List<String> FEEDBACK_USER = List.of("candidate.view", "interview.feedback", "bulk.manage");
    static final List<String> ADMIN = List.of("candidate.view", "interview.feedback", "bulk.manage", "job.manage");
    static final int ASSIGNED_HM = 77;

    @MockitoBean
    JobServiceClient jobServiceClient;
    @MockitoBean
    CandidateServiceClient candidateServiceClient;
    @MockitoBean
    CurrentRequestTokenResolver tokenResolver;

    @BeforeEach
    void setUpSupport() {
        cleanDatabase();
        lenient().when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer forwarded"));
        lenient().when(jobServiceClient.findJob(eq(JOB_ID), anyString()))
                .thenReturn(Optional.of(new JobSummary(JOB_ID, ASSIGNED_HM, "Job")));
    }

    ResultActions patchStatus(UUID applicationId, String token, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    ResultActions actions(UUID applicationId, String token) throws Exception {
        return mockMvc.perform(get("/api/v1/applications/{id}/actions", applicationId)
                .header("Authorization", "Bearer " + token));
    }

    ResultActions bulk(UUID applicationId, String token, String targetStatus) throws Exception {
        return mockMvc.perform(post("/api/v1/applications/bulk-status")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicationIds\":[\"" + applicationId + "\"],\"status\":\"" + targetStatus + "\"}"));
    }

    static String user(int userId, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", "user." + userId)
                .claim("userType", "recruiter")
                .claim("tenantId", TENANT_A)
                .claim("permissions", permissions)
                .claim("type", "access")
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000))
                .signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    /** A staff token nothing but these tests can sign. */
    @TestConfiguration
    static class TestJwtConfiguration {

        static final KeyPair KEY_PAIR = generateKeyPair();

        @Bean
        @Primary
        public PublicKey testJwtPublicKey() {
            return KEY_PAIR.getPublic();
        }

        private static KeyPair generateKeyPair() {
            try {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                return generator.generateKeyPair();
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }
    }
}
