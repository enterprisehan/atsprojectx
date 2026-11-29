package com.handigital.talenthiring.authservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.repository.CandidateActivationTokenRepository;
import com.handigital.talenthiring.authservice.repository.RefreshTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.service.PermissionService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /api/v1/auth/candidate/provision end to end against the real schema
 * (Testcontainers PostgreSQL): the caller's tenant is the trusted tenant, and
 * provisioning never adopts, modifies or issues a token for a staff/admin
 * account or another tenant's account.
 */
@SpringBootTest
class CandidateProvisioningSecurityTest {

    private static final String TENANT_A = "prov-sec-a";
    private static final String TENANT_B = "prov-sec-b";

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private CandidateActivationTokenRepository tokenRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private PermissionService permissionService;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<String> createdUsernames = new ArrayList<>();
    private MockMvc mockMvc;
    private String recruiterTokenA;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        User recruiter = createUser(unique("rec") , "RECRUITER", TENANT_A, true);
        recruiterTokenA = jwtService.generateAccessToken(recruiter.getId(), recruiter.getUsername(),
                recruiter.getUserType(), TENANT_A, permissionService.permissionsFor(TENANT_A, "RECRUITER"));
    }

    @AfterEach
    void tearDown() {
        // Activation tokens go with their user (ON DELETE CASCADE).
        for (String username : createdUsernames) {
            userRepository.findByUsername(username).ifPresent(user -> {
                refreshTokenRepository.clearReplacedByReferences(user.getId());
                refreshTokenRepository.deleteByUserId(user.getId());
                userRepository.delete(user);
            });
        }
        createdUsernames.clear();
    }

    private String unique(String base) {
        return base + System.nanoTime() + "@example.com";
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

    private ResultActions provision(String email, String bodyTenant) throws Exception {
        return provision(email, bodyTenant, 501);
    }

    private ResultActions provision(String email, String bodyTenant, int candidateId) throws Exception {
        createdUsernames.add(email);
        String body = objectMapper.writeValueAsString(Map.of(
                "candidateId", candidateId, "email", email, "name", "Candidate", "tenantId", bodyTenant));
        return mockMvc.perform(post("/api/v1/auth/candidate/provision")
                .header("Authorization", "Bearer " + recruiterTokenA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void assertUnchanged(User before) {
        User after = userRepository.findById(before.getId()).orElseThrow();
        assertEquals(before.getPassword(), after.getPassword());
        assertEquals(before.getVerified(), after.getVerified());
        assertEquals(before.getUserType(), after.getUserType());
        assertEquals(before.getTenantId(), after.getTenantId());
        assertTrue(tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(before.getId(), TENANT_A).isEmpty());
        assertTrue(tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(before.getId(), TENANT_B).isEmpty());
    }

    @Test
    void sameTenantNewCandidate_isCreatedInCallerTenant_andIsIdempotent() throws Exception {
        String email = unique("new");

        provision(email, TENANT_A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.tokenGenerated").value(true));

        User created = userRepository.findByUsername(email).orElseThrow();
        assertEquals(TENANT_A, created.getTenantId());
        assertEquals("CANDIDATE", created.getUserType());
        assertFalse(created.getVerified());
        assertEquals(501, created.getCandidateId());
        assertEquals(1, tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(created.getId(), TENANT_A).size());

        provision(email, TENANT_A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_ACTIVATION"))
                .andExpect(jsonPath("$.userId").value(created.getId()))
                .andExpect(jsonPath("$.tokenGenerated").value(false));
        assertEquals(1, tokenRepository.findByUserIdAndTenantIdOrderByCreatedAtDesc(created.getId(), TENANT_A).size());
        assertEquals(created.getId(), userRepository.findByTenantIdAndCandidateId(TENANT_A, 501).orElseThrow().getId());
        assertEquals(501, userRepository.findById(created.getId()).orElseThrow().getCandidateId());
    }

    // ------------------------------------------------- candidate identity

    @Test
    void candidateAlreadyBound_secondEmailIsRejected_andMappingUnchanged() throws Exception {
        String first = unique("first");
        provision(first, TENANT_A, 601).andExpect(status().isOk());
        Integer boundUserId = userRepository.findByUsername(first).orElseThrow().getId();

        String second = unique("second");
        provision(second, TENANT_A, 601).andExpect(status().isConflict());

        assertTrue(userRepository.findByUsername(second).isEmpty());
        assertEquals(boundUserId, userRepository.findByTenantIdAndCandidateId(TENANT_A, 601).orElseThrow().getId());
    }

    @Test
    void boundAccountProvisionedForDifferentCandidate_isRejected() throws Exception {
        String email = unique("rebind");
        provision(email, TENANT_A, 602).andExpect(status().isOk());

        provision(email, TENANT_A, 603).andExpect(status().isConflict());

        assertEquals(602, userRepository.findByUsername(email).orElseThrow().getCandidateId());
        assertTrue(userRepository.findByTenantIdAndCandidateId(TENANT_A, 603).isEmpty());
    }

    @Test
    void legacyUnboundCandidateAccount_isBoundByExplicitProvisioning() throws Exception {
        User legacy = createUser(unique("legacy"), "CANDIDATE", TENANT_A, true);
        assertNull(legacy.getCandidateId());

        provision(legacy.getEmail(), TENANT_A, 604)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ALREADY_ACTIVE"));

        User after = userRepository.findById(legacy.getId()).orElseThrow();
        assertEquals(604, after.getCandidateId());
        assertEquals(legacy.getPassword(), after.getPassword());
    }

    @Test
    void database_refusesCandidateIdOnNonCandidateAccount() {
        User staff = createUser(unique("dbguard"), "RECRUITER", TENANT_A, true);
        staff.setCandidateId(605);

        assertThrows(DataIntegrityViolationException.class, () -> userRepository.saveAndFlush(staff));
    }

    @Test
    void candidateLoginAndRefresh_issueJwtWithCandidateIdAndTenant() throws Exception {
        String email = unique("login");
        provision(email, TENANT_A, 606).andExpect(status().isOk());
        // Stand-in for activation (the raw token is never exposed): set a password and verify.
        User account = userRepository.findByUsername(email).orElseThrow();
        account.setPassword(passwordEncoder.encode("Candidate-Passw0rd!"));
        account.setVerified(true);
        userRepository.save(account);

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", email, "password", "Candidate-Passw0rd!"))))
                .andExpect(status().isOk())
                .andReturn();
        assertCandidateClaims(login.getResponse().getCookie(CookieService.ACCESS_COOKIE), account.getId(), 606);

        Cookie refreshCookie = login.getResponse().getCookie(CookieService.REFRESH_COOKIE);
        assertNotNull(refreshCookie);
        MvcResult refreshed = mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isOk())
                .andReturn();
        assertCandidateClaims(refreshed.getResponse().getCookie(CookieService.ACCESS_COOKIE), account.getId(), 606);
    }

    @Test
    void staffLogin_neverCarriesCandidateId() throws Exception {
        User staff = createUser(unique("stafflogin"), "RECRUITER", TENANT_A, true);

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", staff.getUsername(), "password", "Original-Passw0rd!"))))
                .andExpect(status().isOk())
                .andReturn();

        Claims claims = jwtService.validateToken(
                login.getResponse().getCookie(CookieService.ACCESS_COOKIE).getValue(), "access");
        assertNull(claims.get(JwtService.CANDIDATE_ID_CLAIM));
        assertEquals("RECRUITER", claims.get("userType", String.class));
    }

    private void assertCandidateClaims(Cookie accessCookie, Integer userId, int candidateId) {
        assertNotNull(accessCookie);
        Claims claims = jwtService.validateToken(accessCookie.getValue(), "access");
        assertEquals(String.valueOf(userId), claims.getSubject());
        assertEquals(candidateId, claims.get(JwtService.CANDIDATE_ID_CLAIM, Integer.class));
        assertEquals(TENANT_A, claims.get("tenantId", String.class));
        assertEquals("CANDIDATE", claims.get("userType", String.class));
        @SuppressWarnings("unchecked")
        List<String> permissions = claims.get("permissions", List.class);
        assertEquals(java.util.Set.copyOf(permissionService.permissionsFor(TENANT_A, "CANDIDATE")),
                java.util.Set.copyOf(permissions));
    }

    @Test
    void bodyTenantDifferentFromCallerTenant_isRejected_andNothingIsCreated() throws Exception {
        String email = unique("xtenant");

        provision(email, TENANT_B)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("TENANT_MISMATCH"));

        assertTrue(userRepository.findByUsername(email).isEmpty());
    }

    @Test
    void unverifiedStaffAccountInSameTenant_cannotBeTakenOver() throws Exception {
        User staff = createUser(unique("staff"), "RECRUITER", TENANT_A, false);

        provision(staff.getEmail(), TENANT_A).andExpect(status().isConflict());

        assertUnchanged(staff);
    }

    @Test
    void adminAndManagementAccountsInSameTenant_cannotBeTakenOver() throws Exception {
        for (String type : List.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER")) {
            User admin = createUser(unique(type.toLowerCase()), type, TENANT_A, false);

            provision(admin.getEmail(), TENANT_A).andExpect(status().isConflict());

            assertUnchanged(admin);
        }
    }

    @Test
    void accountInAnotherTenant_isNeitherAdoptedNorModified() throws Exception {
        // Same email already a login in tenant B — as a candidate and as staff.
        for (String type : List.of("CANDIDATE", "RECRUITER")) {
            User other = createUser(unique("other" + type.toLowerCase()), type, TENANT_B, false);

            provision(other.getEmail(), TENANT_A).andExpect(status().isConflict());

            assertUnchanged(other);
        }
    }

    @Test
    void unauthenticatedProvisioning_isRejected() throws Exception {
        String email = unique("anon");
        createdUsernames.add(email);

        mockMvc.perform(post("/api/v1/auth/candidate/provision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "candidateId", 1, "email", email, "name", "C", "tenantId", TENANT_A))))
                .andExpect(result -> assertTrue(
                        result.getResponse().getStatus() == 401 || result.getResponse().getStatus() == 403));

        assertTrue(userRepository.findByUsername(email).isEmpty());
    }
}
