package com.handigital.talenthiring.offerservice.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;

import java.util.List;
import java.util.Set;

import static com.handigital.talenthiring.offerservice.testsupport.SecurityProbeController.RESTRICTED_PATH;
import static com.handigital.talenthiring.offerservice.testsupport.SecurityProbeController.RESTRICTED_PERMISSION;
import static com.handigital.talenthiring.offerservice.testsupport.SecurityProbeController.WHOAMI_PATH;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the real security filter chain with the bundled public key.
 *
 * There is no Offer business API yet, so protected behaviour is observed
 * through the test-only SecurityProbeController mapped under /api/v1/offers.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OfferSecurityIntegrationTest {

    private static final String OFFERS_PATH = "/api/v1/offers";
    private static final String PUBLIC_REVIEW_PATH = "/api/v1/offers/public/review";
    private static final String PUBLIC_RESPOND_PATH = "/api/v1/offers/public/respond";

    @Autowired
    private MockMvc mockMvc;

    private static String validToken() {
        return TestJwtIssuer.accessToken(42, "recruiter.user", "RECRUITER", "tenant-a",
                Set.of("offer.view", "offer.create"));
    }

    private static ResultMatcher json401(String path) {
        return result -> {
            status().isUnauthorized().match(result);
            content().contentTypeCompatibleWith("application/json").match(result);
            jsonPath("$.status").value(401).match(result);
            jsonPath("$.error").value("AUTH_ERROR").match(result);
            jsonPath("$.path").value(path).match(result);
        };
    }

    // --- unauthenticated / rejected tokens --------------------------------

    @Test
    void noToken_onProtectedEndpoint_returnsJson401() throws Exception {
        mockMvc.perform(get(WHOAMI_PATH))
                .andExpect(json401(WHOAMI_PATH))
                .andExpect(jsonPath("$.message").value("Not authenticated."))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    @Test
    void offersCollectionPath_remainsProtected() throws Exception {
        mockMvc.perform(get(OFFERS_PATH)).andExpect(json401(OFFERS_PATH));
        mockMvc.perform(post(OFFERS_PATH)).andExpect(json401(OFFERS_PATH));
        mockMvc.perform(get(OFFERS_PATH + "/123")).andExpect(json401(OFFERS_PATH + "/123"));
    }

    @Test
    void tokenWithoutTenant_returns401() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "user", "RECRUITER", null, Set.of("offer.view"));

        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + token))
                .andExpect(json401(WHOAMI_PATH));
    }

    @Test
    void tokenWithBlankTenant_returns401() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "user", "RECRUITER", "  ", Set.of("offer.view"));

        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + token))
                .andExpect(json401(WHOAMI_PATH));
    }

    @Test
    void refreshToken_returns401() throws Exception {
        mockMvc.perform(get(WHOAMI_PATH)
                        .header("Authorization", "Bearer " + TestJwtIssuer.refreshToken(1, "tenant-a")))
                .andExpect(json401(WHOAMI_PATH));
    }

    @Test
    void otherWrongTokenType_returns401_viaCookieToo() throws Exception {
        String token = TestJwtIssuer.tokenOfType("offer_public", 1, "tenant-a");

        mockMvc.perform(get(WHOAMI_PATH).cookie(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, token)))
                .andExpect(json401(WHOAMI_PATH));
    }

    @Test
    void malformedToken_returns401() throws Exception {
        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer not-a-jwt"))
                .andExpect(json401(WHOAMI_PATH));
    }

    @Test
    void tokenSignedWithUntrustedKey_returns401() throws Exception {
        String token = TestJwtIssuer.accessTokenSignedWithUntrustedKey(1, "tenant-a");

        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + token))
                .andExpect(json401(WHOAMI_PATH));
    }

    @Test
    void expiredToken_returns401() throws Exception {
        String token = TestJwtIssuer.expiredAccessToken(1, "user", "RECRUITER", "tenant-a", Set.of());

        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + token))
                .andExpect(json401(WHOAMI_PATH));
    }

    // --- successful authentication ----------------------------------------

    @Test
    void validBearerToken_authenticates() throws Exception {
        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + validToken()))
                .andExpect(status().isOk());
    }

    @Test
    void validAccessCookie_authenticates() throws Exception {
        mockMvc.perform(get(WHOAMI_PATH).cookie(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(42));
    }

    @Test
    void accessCookie_takesPrecedenceOverBearerHeader() throws Exception {
        String cookieToken = TestJwtIssuer.accessToken(7, "cookie.user", "HR_MANAGER", "tenant-cookie", Set.of());
        String headerToken = TestJwtIssuer.accessToken(8, "header.user", "RECRUITER", "tenant-header", Set.of());

        mockMvc.perform(get(WHOAMI_PATH)
                        .cookie(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, cookieToken))
                        .header("Authorization", "Bearer " + headerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(7))
                .andExpect(jsonPath("$.tenantId").value("tenant-cookie"));
    }

    @Test
    void principal_carriesUserIdTenantAndUsername() throws Exception {
        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + validToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(42))
                .andExpect(jsonPath("$.tenantId").value("tenant-a"))
                .andExpect(jsonPath("$.username").value("recruiter.user"));
    }

    @Test
    void principal_preservesCanonicalUppercaseUserType() throws Exception {
        for (String role : List.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER", "RECRUITER",
                "HIRING_MANAGER", "INTERVIEW_PANELIST")) {
            String token = TestJwtIssuer.accessToken(1, "user", role, "tenant-a", Set.of());

            mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.userType").value(role));
        }
    }

    @Test
    void permissions_becomeSpringAuthoritiesVerbatim() throws Exception {
        mockMvc.perform(get(WHOAMI_PATH).header("Authorization", "Bearer " + validToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions", containsInAnyOrder("offer.view", "offer.create")))
                .andExpect(jsonPath("$.authorities", containsInAnyOrder("offer.view", "offer.create")));
    }

    // --- authorization (403) ----------------------------------------------

    @Test
    void permissionAuthority_grantsAccessToPreAuthorizedEndpoint() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "hr.user", "HR_MANAGER", "tenant-a",
                Set.of(RESTRICTED_PERMISSION));

        mockMvc.perform(get(RESTRICTED_PATH).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.granted").value(true));
    }

    @Test
    void authenticatedWithoutPermission_returnsJson403() throws Exception {
        // The role name alone grants nothing — only permission authorities do.
        String token = TestJwtIssuer.accessToken(1, "admin", "SYSTEM_ADMIN", "tenant-a", Set.of("offer.view"));

        mockMvc.perform(get(RESTRICTED_PATH).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"))
                .andExpect(jsonPath("$.path").value(RESTRICTED_PATH))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    // --- public candidate offer paths -------------------------------------

    @Test
    void publicOfferReview_isPermittedWithoutStaffAuthentication() throws Exception {
        int status = mockMvc.perform(get(PUBLIC_REVIEW_PATH))
                .andReturn().getResponse().getStatus();

        // No controller exists yet (404); the point is security did not block it.
        assertNotEquals(401, status);
        assertNotEquals(403, status);
    }

    @Test
    void publicOfferRespond_isPermittedWithoutStaffAuthentication() throws Exception {
        int status = mockMvc.perform(post(PUBLIC_RESPOND_PATH))
                .andReturn().getResponse().getStatus();

        assertNotEquals(401, status);
        assertNotEquals(403, status);
    }

    @Test
    void publicOfferPaths_areOnlyOpenForTheirOwnMethod() throws Exception {
        mockMvc.perform(post(PUBLIC_REVIEW_PATH)).andExpect(json401(PUBLIC_REVIEW_PATH));
        mockMvc.perform(get(PUBLIC_RESPOND_PATH)).andExpect(json401(PUBLIC_RESPOND_PATH));
    }

    @Test
    void publicOfferPath_withGarbageStaffCookie_isStillPermitted() throws Exception {
        int status = mockMvc.perform(get(PUBLIC_REVIEW_PATH)
                        .cookie(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, "not-a-jwt")))
                .andReturn().getResponse().getStatus();

        assertNotEquals(401, status);
        assertNotEquals(403, status);
    }
}
