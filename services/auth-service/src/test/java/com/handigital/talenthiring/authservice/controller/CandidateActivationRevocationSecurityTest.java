package com.handigital.talenthiring.authservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.CandidateActivationOutboxRepository;
import com.handigital.talenthiring.authservice.repository.CandidateActivationTokenRepository;
import com.handigital.talenthiring.authservice.repository.RefreshTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.service.PermissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /api/v1/auth/candidate/{userId}/activation/revoke against the real
 * security chain and database: user.manage only, tenant from the JWT only, a
 * pending CANDIDATE account only — and nothing but the usable token changes.
 */
@SpringBootTest
class CandidateActivationRevocationSecurityTest {

    private static final String TENANT_A = "revoke-sec-a";
    private static final String TENANT_B = "revoke-sec-b";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private UserRepository userRepository;
    @Autowired private CandidateActivationTokenRepository tokenRepository;
    @Autowired private CandidateActivationOutboxRepository outboxRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;
    @Autowired private PermissionService permissionService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<String> createdUsernames = new ArrayList<>();
    private MockMvc mockMvc;
    private String recruiterTokenA;
    private String managementTokenA;
    private String managementTokenB;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        recruiterTokenA = accessToken(createUser(unique("rec"), "RECRUITER", TENANT_A, true));
        managementTokenA = accessToken(createUser(unique("mgmt-a"), "MANAGEMENT", TENANT_A, true));
        managementTokenB = accessToken(createUser(unique("mgmt-b"), "MANAGEMENT", TENANT_B, true));
    }

    @AfterEach
    void tearDown() {
        for (String username : createdUsernames) {
            userRepository.findByUsername(username).ifPresent(user -> {
                refreshTokenRepository.clearReplacedByReferences(user.getId());
                refreshTokenRepository.deleteByUserId(user.getId());
                userRepository.delete(user);
            });
        }
        createdUsernames.clear();
    }

    // ---------------------------------------------------------------- success

    @Test
    void userManager_revokesThePendingCandidatesToken_andNothingElseChanges() throws Exception {
        User candidate = provisionedPendingCandidate(unique("cand"), 9101);
        int outboxRowsBefore = outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT_A, candidate.getId()).size();
        assertEquals(1, outboxRowsBefore, "provisioning queued exactly one activation email");

        revoke(candidate.getId(), managementTokenA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(1));

        List<CandidateActivationToken> tokens = tokens(candidate.getId(), TENANT_A);
        assertEquals(1, tokens.size(), "no token was issued");
        assertNotNull(tokens.getFirst().getRevokedAt(), "the token is revoked");
        assertNull(tokens.getFirst().getUsedAt(), "the token was not consumed");
        assertEquals(outboxRowsBefore,
                outboxRepository.findByTenantIdAndUserIdOrderByCreatedAtAsc(TENANT_A, candidate.getId()).size(),
                "no notification was queued");
        User after = userRepository.findById(candidate.getId()).orElseThrow();
        assertFalse(after.getVerified(), "the account stays pending");
        assertEquals(candidate.getPassword(), after.getPassword());
        assertEquals(candidate.getActive(), after.getActive());

        // Idempotent.
        revoke(candidate.getId(), managementTokenA).andExpect(status().isOk()).andExpect(jsonPath("$.revoked").value(0));
    }

    // ------------------------------------------------------------ refusals

    @Test
    void withoutUserManage_isForbidden_andTheTokenIsUntouched() throws Exception {
        User candidate = provisionedPendingCandidate(unique("cand-rec"), 9102);

        revoke(candidate.getId(), recruiterTokenA).andExpect(status().isForbidden());

        assertNull(tokens(candidate.getId(), TENANT_A).getFirst().getRevokedAt());
    }

    @Test
    void unauthenticated_isRejected_andTheTokenIsUntouched() throws Exception {
        User candidate = provisionedPendingCandidate(unique("cand-anon"), 9103);

        mockMvc.perform(post("/api/v1/auth/candidate/{userId}/activation/revoke", candidate.getId()))
                .andExpect(status().isUnauthorized());

        assertNull(tokens(candidate.getId(), TENANT_A).getFirst().getRevokedAt());
    }

    @Test
    void anotherTenantsUserManager_getsNotFound_andTheTokenIsUntouched() throws Exception {
        User candidate = provisionedPendingCandidate(unique("cand-x"), 9104);

        revoke(candidate.getId(), managementTokenB)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        assertNull(tokens(candidate.getId(), TENANT_A).getFirst().getRevokedAt());
    }

    @Test
    void staffAccounts_activatedCandidates_andUnknownUsers_allGetTheSameNotFound() throws Exception {
        User staff = createUser(unique("staff"), "RECRUITER", TENANT_A, false);
        User activated = createUser(unique("activated"), "CANDIDATE", TENANT_A, true);

        String staffBody = revoke(staff.getId(), managementTokenA).andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        String activatedBody = revoke(activated.getId(), managementTokenA).andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();
        String unknownBody = revoke(Integer.MAX_VALUE, managementTokenA).andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        assertEquals(message(staffBody), message(activatedBody));
        assertEquals(message(staffBody), message(unknownBody));
        assertTrue(userRepository.findById(staff.getId()).orElseThrow().getActive(), "staff account untouched");
    }

    // ---------------------------------------------------------------- helpers

    private ResultActions revoke(Integer userId, String bearer) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/candidate/{userId}/activation/revoke", userId)
                .header("Authorization", "Bearer " + bearer));
    }

    /** Provisions through the existing staff endpoint, so the token and its outbox row are the real ones. */
    private User provisionedPendingCandidate(String email, int candidateId) throws Exception {
        createdUsernames.add(email);
        mockMvc.perform(post("/api/v1/auth/candidate/provision")
                        .header("Authorization", "Bearer " + recruiterTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "candidateId", candidateId, "email", email, "name", "Revocation Candidate",
                                "tenantId", TENANT_A))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"));
        User candidate = userRepository.findByUsername(email).orElseThrow();
        List<CandidateActivationToken> tokens = tokens(candidate.getId(), TENANT_A);
        assertEquals(1, tokens.size());
        assertNull(tokens.getFirst().getRevokedAt());
        return candidate;
    }

    private List<CandidateActivationToken> tokens(Integer userId, String tenantId) {
        return tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(userId, tenantId);
    }

    private String accessToken(User user) {
        return jwtService.generateAccessToken(user.getId(), user.getUsername(), user.getUserType(), user.getTenantId(),
                permissionService.permissionsFor(user.getTenantId(), user.getUserType()));
    }

    private User createUser(String email, String userType, String tenantId, boolean verified) {
        User user = new User();
        user.setTenantId(tenantId);
        user.setUsername(email);
        user.setEmail(email);
        user.setName("Existing " + userType);
        user.setUserType(userType);
        user.setPassword(passwordEncoder.encode("Original-Passw0rd!"));
        user.setActive(true);
        user.setVerified(verified);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        createdUsernames.add(email);
        return userRepository.save(user);
    }

    private String message(String body) throws Exception {
        return String.valueOf(objectMapper.readValue(body, Map.class).get("message"));
    }

    private static String unique(String base) {
        return base + System.nanoTime() + "@example.com";
    }
}
