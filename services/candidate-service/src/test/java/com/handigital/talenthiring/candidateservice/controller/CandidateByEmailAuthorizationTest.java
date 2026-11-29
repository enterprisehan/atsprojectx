package com.handigital.talenthiring.candidateservice.controller;

import com.handigital.talenthiring.candidateservice.config.SecurityConfig;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import com.handigital.talenthiring.candidateservice.mapper.CandidateDtoMapper;
import com.handigital.talenthiring.candidateservice.security.AuthenticatedUser;
import com.handigital.talenthiring.candidateservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.candidateservice.security.JwtAuthenticationFilter;
import com.handigital.talenthiring.candidateservice.security.JwtService;
import com.handigital.talenthiring.candidateservice.service.CandidateResumeMigrationService;
import com.handigital.talenthiring.candidateservice.service.CandidateService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/v1/candidates/by-email: a CANDIDATE token may resolve only its own
 * record (JWT username = normalized email, tenant from the JWT); staff keep
 * their candidate.view access. Refusals happen before any lookup.
 */
@WebMvcTest(CandidateController.class)
@Import({ SecurityConfig.class, JwtAuthenticationFilter.class, CandidateDtoMapper.class,
        CurrentRequestTokenResolver.class })
class CandidateByEmailAuthorizationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final String OWN_EMAIL = "asha@example.com";
    private static final String OTHER_EMAIL = "ravi@example.com";
    private static final String CANDIDATE_TOKEN = "candidate-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CandidateService candidateService;

    @MockitoBean
    private CandidateResumeMigrationService resumeMigrationService;

    @MockitoBean
    private JwtService jwtService;

    private void candidateTokenFor(String username, String tenantId) {
        when(jwtService.validateAndExtractUser(CANDIDATE_TOKEN))
                .thenReturn(new AuthenticatedUser(7, username, "CANDIDATE", tenantId,
                        Set.of("candidate_portal.view")));
    }

    private static Candidate candidate(int id, String email, String tenantId) {
        Candidate candidate = new Candidate();
        candidate.setId(id);
        candidate.setTenantId(tenantId);
        candidate.setName("Candidate " + id);
        candidate.setEmail(email);
        return candidate;
    }

    @Test
    @DisplayName("1. candidate reads own profile -> 200")
    void candidateReadsOwnProfile() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);
        when(candidateService.getByEmail(OWN_EMAIL, TENANT_A)).thenReturn(candidate(1, OWN_EMAIL, TENANT_A));

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OWN_EMAIL)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(1));

        verify(candidateService).getByEmail(OWN_EMAIL, TENANT_A);
    }

    @Test
    @DisplayName("1b. own email matches after trim/case normalization")
    void candidateOwnEmailIsNormalized() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);
        when(candidateService.getByEmail(any(), any())).thenReturn(candidate(1, OWN_EMAIL, TENANT_A));

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", "  Asha@Example.COM ")
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("2. candidate reads another candidate's profile -> 403, no lookup")
    void candidateReadsOtherProfileIsRejected() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);
        when(candidateService.getByEmail(OTHER_EMAIL, TENANT_A)).thenReturn(candidate(2, OTHER_EMAIL, TENANT_A));

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OTHER_EMAIL)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("2b. refusal is identical whether or not the other candidate exists")
    void refusalDoesNotRevealExistence() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);
        when(candidateService.getByEmail(OTHER_EMAIL, TENANT_A)).thenReturn(candidate(2, OTHER_EMAIL, TENANT_A));

        MvcResult existing = mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OTHER_EMAIL)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden())
                .andReturn();
        MvcResult missing = mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", "nobody@example.com")
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden())
                .andReturn();

        assertEquals(
                existing.getResponse().getContentAsString().replaceAll("\"(timestamp|path)\":\"[^\"]*\"", ""),
                missing.getResponse().getContentAsString().replaceAll("\"(timestamp|path)\":\"[^\"]*\"", ""));
    }

    @Test
    @DisplayName("3. candidate in tenant A asserting tenant B -> 403, no lookup")
    void candidateCrossTenantIsRejected() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OWN_EMAIL)
                        .header("X-Tenant-ID", TENANT_B)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("3b. candidate's own email is always looked up in the JWT tenant only")
    void candidateLookupUsesJwtTenant() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_B);
        when(candidateService.getByEmail(OWN_EMAIL, TENANT_B)).thenReturn(null);

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OWN_EMAIL)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isNotFound());

        verify(candidateService).getByEmail(OWN_EMAIL, TENANT_B);
        verify(candidateService, never()).getByEmail(OWN_EMAIL, TENANT_A);
    }

    @Test
    @DisplayName("4. staff with candidate.view reads any candidate in tenant -> 200")
    void staffWithCandidateViewStillWorks() throws Exception {
        when(jwtService.validateAndExtractUser("staff-token"))
                .thenReturn(new AuthenticatedUser(3, "recruiter1", "RECRUITER", TENANT_A,
                        Set.of("candidate.view", "candidate_portal.view")));
        when(candidateService.getByEmail(OTHER_EMAIL, TENANT_A)).thenReturn(candidate(2, OTHER_EMAIL, TENANT_A));

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OTHER_EMAIL)
                        .header("Authorization", "Bearer staff-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(2));
    }

    @Test
    @DisplayName("4b. non-candidate with only candidate_portal.view -> 403")
    void staffWithOnlyPortalViewIsRejected() throws Exception {
        when(jwtService.validateAndExtractUser("portal-only"))
                .thenReturn(new AuthenticatedUser(4, "someone", "CUSTOM_ROLE", TENANT_A,
                        Set.of("candidate_portal.view")));

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OTHER_EMAIL)
                        .header("Authorization", "Bearer portal-only"))
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("4c. a CANDIDATE stays self-only even if its role gains candidate.view")
    void candidateWithStaffPermissionStaysSelfOnly() throws Exception {
        when(jwtService.validateAndExtractUser(CANDIDATE_TOKEN))
                .thenReturn(new AuthenticatedUser(7, OWN_EMAIL, "candidate", TENANT_A,
                        Set.of("candidate_portal.view", "candidate.view")));

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OTHER_EMAIL)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("5. unauthenticated -> 401")
    void unauthenticatedIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/candidates/by-email").param("email", OWN_EMAIL))
                .andExpect(status().isUnauthorized());

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("6a. missing email parameter -> refused, no lookup (existing behavior unchanged)")
    void missingEmailKeepsExistingValidation() throws Exception {
        when(jwtService.validateAndExtractUser("staff-token"))
                .thenReturn(new AuthenticatedUser(3, "recruiter1", "RECRUITER", TENANT_A,
                        Set.of("candidate.view")));

        // Spring rejects the missing required param before the controller runs;
        // the status code is whatever GlobalExceptionHandler already maps it to.
        int status = mockMvc.perform(get("/api/v1/candidates/by-email")
                        .header("Authorization", "Bearer staff-token"))
                .andReturn().getResponse().getStatus();

        org.junit.jupiter.api.Assertions.assertTrue(status >= 400, "expected an error status, got " + status);
        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("6b. blank email from staff -> existing 404 (service returns null)")
    void blankEmailKeepsExistingBehavior() throws Exception {
        when(jwtService.validateAndExtractUser("staff-token"))
                .thenReturn(new AuthenticatedUser(3, "recruiter1", "RECRUITER", TENANT_A,
                        Set.of("candidate.view")));

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", " ")
                        .header("Authorization", "Bearer staff-token"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("6c. candidate with blank email -> 403, no lookup")
    void candidateBlankEmailIsRejected() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", "")
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("7a. duplicate email params cannot smuggle another candidate's email")
    void duplicateEmailParamsCannotBypass() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OWN_EMAIL, OTHER_EMAIL)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", OTHER_EMAIL, OWN_EMAIL)
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("7b. lookalike emails (prefix/suffix/wildcard) are rejected")
    void lookalikeEmailsCannotBypass() throws Exception {
        candidateTokenFor(OWN_EMAIL, TENANT_A);

        for (String probe : new String[] {
                OWN_EMAIL + ".evil.com", "x" + OWN_EMAIL, "%@example.com", "asha@example.com%00", "*" }) {
            mockMvc.perform(get("/api/v1/candidates/by-email")
                            .param("email", probe)
                            .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                    .andExpect(status().isForbidden());
        }

        verify(candidateService, never()).getByEmail(any(), any());
    }

    @Test
    @DisplayName("7c. a candidate whose token has no username can read nothing")
    void candidateWithoutUsernameIsRejected() throws Exception {
        candidateTokenFor("", TENANT_A);

        mockMvc.perform(get("/api/v1/candidates/by-email")
                        .param("email", "")
                        .header("Authorization", "Bearer " + CANDIDATE_TOKEN))
                .andExpect(status().isForbidden());

        verify(candidateService, never()).getByEmail(any(), any());
    }
}
