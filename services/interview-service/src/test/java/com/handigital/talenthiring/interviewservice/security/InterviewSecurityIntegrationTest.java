package com.handigital.talenthiring.interviewservice.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the real security filter chain with the bundled public key.
 *
 * A request that gets past security reaches the interview list (200), as
 * opposed to the JSON 401 the entry point writes for rejected requests.
 * Endpoint-level permission checks live in InterviewControllerIntegrationTest.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewSecurityIntegrationTest {

    private static final String PROTECTED_PATH = "/api/v1/interviews";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void noToken_returnsJson401() throws Exception {
        mockMvc.perform(get(PROTECTED_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"))
                .andExpect(jsonPath("$.path").value(PROTECTED_PATH));
    }

    @Test
    void invalidToken_returns401() throws Exception {
        mockMvc.perform(get(PROTECTED_PATH).header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutTenant_returns401() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "user", "RECRUITER", null, Set.of("interview.schedule"));

        mockMvc.perform(get(PROTECTED_PATH).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshToken_returns401() throws Exception {
        mockMvc.perform(get(PROTECTED_PATH)
                        .header("Authorization", "Bearer " + TestJwtIssuer.refreshToken(1, "tenant-a")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredToken_returns401() throws Exception {
        String token = TestJwtIssuer.expiredAccessToken(1, "user", "RECRUITER", "tenant-a", Set.of());

        mockMvc.perform(get(PROTECTED_PATH).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validBearerToken_passesSecurity() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "user", "RECRUITER", "tenant-a", Set.of("interview.schedule"));

        mockMvc.perform(get(PROTECTED_PATH).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void validAccessCookie_passesSecurity() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "user", "INTERVIEW_PANELIST", "tenant-a",
                Set.of("interview.feedback"));

        mockMvc.perform(get(PROTECTED_PATH).cookie(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, token)))
                .andExpect(status().isOk());
    }
}
