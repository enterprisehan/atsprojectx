package com.handigital.talenthiring.authservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.entity.RefreshToken;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.permissions.Perm;
import com.handigital.talenthiring.authservice.repository.RefreshTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.security.RefreshTokenService;
import com.handigital.talenthiring.authservice.service.PermissionService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class AuthControllerTest {

    private static final String TENANT = "auth-controller-test";

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;
    @Autowired
    private RefreshTokenService refreshTokenService;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private PermissionService permissionService;

    private final List<Integer> createdUserIds = new ArrayList<>();

    private void init() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    @AfterEach
    void tearDown() {
        for (Integer id : createdUserIds) {
            refreshTokenRepository.clearReplacedByReferences(id);
            refreshTokenRepository.deleteByUserId(id);
            userRepository.deleteById(id);
        }
        createdUserIds.clear();
    }

    private User createUser(String username, String password, String userType, boolean active, boolean verified) {
        User user = new User();
        user.setTenantId(TENANT);
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(password));
        user.setName("Test " + username);
        user.setEmail(username + "@example.com");
        user.setUserType(userType);
        user.setActive(active);
        user.setVerified(verified);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        User saved = userRepository.save(user);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private String uniqueUsername(String base) {
        return base + "_" + System.nanoTime();
    }

    // -------------------------------------------------------------- login

    @Test
    void login_withValidCredentials_shouldSucceedAndSetCookies() throws Exception {
        init();
        String username = uniqueUsername("loginok");
        createUser(username, "Passw0rd!", "RECRUITER", true, true);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(cookie().exists(CookieService.ACCESS_COOKIE))
                .andExpect(cookie().exists(CookieService.REFRESH_COOKIE))
                .andExpect(cookie().exists(CookieService.CSRF_COOKIE));
    }

    @Test
    void login_fromUntrustedPeer_recordsThePeerAddress_notTheSpoofedForwardedFor() throws Exception {
        init();
        String username = uniqueUsername("loginspoof");
        User user = createUser(username, "Passw0rd!", "RECRUITER", true, true);

        mockMvc.perform(post("/api/v1/auth/login")
                        .with(request -> { request.setRemoteAddr("203.0.113.5"); return request; })
                        .header("X-Forwarded-For", "198.51.100.77")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isOk());

        assertEquals(List.of("203.0.113.5"), recordedSessionIps(user));
    }

    @Test
    void login_throughTrustedProxy_recordsTheForwardedClientAddress() throws Exception {
        init();
        String username = uniqueUsername("loginproxied");
        User user = createUser(username, "Passw0rd!", "RECRUITER", true, true);

        // 127.0.0.1 is in the default trusted-proxy list.
        mockMvc.perform(post("/api/v1/auth/login")
                        .with(request -> { request.setRemoteAddr("127.0.0.1"); return request; })
                        .header("X-Forwarded-For", "198.51.100.78")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isOk());

        assertEquals(List.of("198.51.100.78"), recordedSessionIps(user));
    }

    private List<String> recordedSessionIps(User user) {
        return refreshTokenRepository.findByUserIdAndRevokedAtIsNull(user.getId()).stream()
                .map(RefreshToken::getIpAddress)
                .toList();
    }

    @Test
    void login_withInvalidUsername_shouldReturnUnauthorized() throws Exception {
        init();
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(uniqueUsername("nosuch"), "whatever")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void login_withInvalidPassword_shouldReturnUnauthorized() throws Exception {
        init();
        String username = uniqueUsername("badpw");
        createUser(username, "Passw0rd!", "RECRUITER", true, true);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "wrong-password")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void login_withInactiveAccount_shouldReturnUnauthorized() throws Exception {
        init();
        String username = uniqueUsername("inactive");
        createUser(username, "Passw0rd!", "RECRUITER", false, true);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("not active")));
    }

    @Test
    void login_withUnverifiedAccount_shouldReturnUnauthorized() throws Exception {
        init();
        String username = uniqueUsername("unverified");
        createUser(username, "Passw0rd!", "RECRUITER", true, false);

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("not verified")));
    }

    @Test
    void loginRecruiter_withManagementAccount_shouldBeRejected() throws Exception {
        init();
        String username = uniqueUsername("mgmtonly");
        createUser(username, "Passw0rd!", "MANAGEMENT", true, true);

        mockMvc.perform(post("/api/v1/auth/login/recruiter")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------- JWT permissions claim

    /**
     * The access token's {@code permissions} claim is what candidate-service /
     * job-service / application-service are meant to authorize against locally
     * (no callback to auth-service). This asserts the claim actually matches
     * {@link PermissionService}'s canonical, dot-lowercase strings — the exact
     * class of bug found downstream (a permission enum serializing as
     * {@code CAND_SCREEN} instead of {@code candidate.screen}, so it never
     * matched this claim) must never originate here.
     */
    @Test
    void login_asRecruiter_accessTokenPermissionsClaim_matchesCanonicalRecruiterPermissions() throws Exception {
        init();
        String username = uniqueUsername("permsrecruiter");
        createUser(username, "Passw0rd!", "RECRUITER", true, true);

        String accessToken = loginAndGetAccessToken(username, "Passw0rd!");
        Claims claims = jwtService.validateToken(accessToken, "access");

        @SuppressWarnings("unchecked")
        List<String> claimPermissions = claims.get("permissions", List.class);
        assertNotNull(claimPermissions);

        Set<String> expected = permissionService.permissionsFor(TENANT, "RECRUITER");
        assertEquals(expected, Set.copyOf(claimPermissions));

        // Recruiters hold the screening decision in this system.
        assertTrue(claimPermissions.contains(Perm.CAND_SCREEN));
        // Never the legacy/invented UPPER_SNAKE convention.
        assertFalse(claimPermissions.contains("CAND_SCREEN"));
        assertFalse(claimPermissions.contains("INTERVIEW_FEEDBACK"));
    }

    @Test
    void login_asManagement_accessTokenPermissionsClaim_containsEveryPermission() throws Exception {
        init();
        String username = uniqueUsername("permsmgmt");
        createUser(username, "Passw0rd!", "MANAGEMENT", true, true);

        String accessToken = loginAndGetAccessToken(username, "Passw0rd!");
        Claims claims = jwtService.validateToken(accessToken, "access");

        @SuppressWarnings("unchecked")
        List<String> claimPermissions = claims.get("permissions", List.class);
        assertNotNull(claimPermissions);
        assertEquals(Perm.ALL, Set.copyOf(claimPermissions));
    }

    @Test
    void login_accessTokenClaims_includeUserIdTenantIdAndUserType() throws Exception {
        init();
        String username = uniqueUsername("claimscheck");
        User user = createUser(username, "Passw0rd!", "RECRUITER", true, true);

        String accessToken = loginAndGetAccessToken(username, "Passw0rd!");
        Claims claims = jwtService.validateToken(accessToken, "access");

        assertEquals(String.valueOf(user.getId()), claims.getSubject());
        assertEquals(TENANT, claims.get("tenantId", String.class));
        assertEquals("RECRUITER", claims.get("userType", String.class));
        assertEquals("access", claims.get("type", String.class));
        assertNotNull(claims.getIssuedAt());
        assertNotNull(claims.getExpiration());
    }

    @Test
    void login_forEachCanonicalRole_accessTokenCarriesCanonicalUserTypeAndMatchingPermissions() throws Exception {
        init();

        for (String canonicalUserType : List.of(
                "SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER",
                "RECRUITER", "HIRING_MANAGER", "INTERVIEW_PANELIST")) {

            String username = uniqueUsername("canon_" + canonicalUserType.toLowerCase());
            createUser(username, "Passw0rd!", canonicalUserType, true, true);

            String accessToken = loginAndGetAccessToken(username, "Passw0rd!");
            Claims claims = jwtService.validateToken(accessToken, "access");

            assertEquals(canonicalUserType, claims.get("userType", String.class),
                    "JWT userType claim must be the canonical role name");

            @SuppressWarnings("unchecked")
            List<String> claimPermissions = claims.get("permissions", List.class);
            assertNotNull(claimPermissions);

            Set<String> expected = permissionService.permissionsFor(TENANT, canonicalUserType);
            assertEquals(expected, Set.copyOf(claimPermissions),
                    "JWT permissions claim must match the role's permission set for " + canonicalUserType);
        }
    }

    @Test
    void refresh_reissuedAccessToken_alsoCarriesThePermissionsClaim() throws Exception {
        init();
        String username = uniqueUsername("permsrefresh");
        createUser(username, "Passw0rd!", "RECRUITER", true, true);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isOk())
                .andReturn();
        Cookie refreshCookie = loginResult.getResponse().getCookie(CookieService.REFRESH_COOKIE);
        assertNotNull(refreshCookie);

        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isOk())
                .andReturn();
        Cookie newAccessCookie = refreshResult.getResponse().getCookie(CookieService.ACCESS_COOKIE);
        assertNotNull(newAccessCookie);

        Claims claims = jwtService.validateToken(newAccessCookie.getValue(), "access");
        @SuppressWarnings("unchecked")
        List<String> claimPermissions = claims.get("permissions", List.class);
        assertNotNull(claimPermissions);
        assertEquals(permissionService.permissionsFor(TENANT, "RECRUITER"), Set.copyOf(claimPermissions));
    }

    // ------------------------------------------------------------ refresh

    @Test
    void refresh_withValidCookie_shouldRotateTokens() throws Exception {
        init();
        String username = uniqueUsername("refreshok");
        createUser(username, "Passw0rd!", "RECRUITER", true, true);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isOk())
                .andReturn();

        Cookie refreshCookie = loginResult.getResponse().getCookie(CookieService.REFRESH_COOKIE);
        assertNotNull(refreshCookie);

        mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isOk())
                .andExpect(cookie().exists(CookieService.REFRESH_COOKIE));
    }

    @Test
    void refresh_withoutCookie_shouldReturnUnauthorized() throws Exception {
        init();
        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refresh_withExpiredToken_shouldReturnUnauthorized() throws Exception {
        init();
        String username = uniqueUsername("expiredrefresh");
        User user = createUser(username, "Passw0rd!", "RECRUITER", true, true);

        RefreshTokenService.GeneratedRefreshToken generated = refreshTokenService.createRefreshToken(user.getId());
        RefreshToken entity = generated.entity();
        entity.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).minusDays(1));
        refreshTokenRepository.save(entity);

        Cookie refreshCookie = new Cookie(CookieService.REFRESH_COOKIE, generated.rawToken());
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isUnauthorized())
                // expired refresh token
                .andExpect(jsonPath("$.error").value("REFRESH_TOKEN_EXPIRED"));
    }

    @Test
    void refresh_reuseOfRotatedToken_shouldRevokeAllSessionsAndReject() throws Exception {
        init();
        String username = uniqueUsername("reuse");
        createUser(username, "Passw0rd!", "RECRUITER", true, true);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isOk())
                .andReturn();
        Cookie originalRefresh = loginResult.getResponse().getCookie(CookieService.REFRESH_COOKIE);
        assertNotNull(originalRefresh);

        // First refresh: legitimate rotation, succeeds and revokes the original token.
        MvcResult firstRefresh = mockMvc.perform(post("/api/v1/auth/refresh").cookie(originalRefresh))
                .andExpect(status().isOk())
                .andReturn();
        Cookie rotatedRefresh = firstRefresh.getResponse().getCookie(CookieService.REFRESH_COOKIE);
        assertNotNull(rotatedRefresh);
        assertNotEquals(originalRefresh.getValue(), rotatedRefresh.getValue());

        // Replaying the ORIGINAL (now-revoked) token is reuse — must be rejected...
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(originalRefresh))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("REFRESH_TOKEN_REUSE_DETECTED"));

        // ...and must have revoked the legitimately-rotated session too, so it can
        // no longer be used either (every active session terminated for safety).
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(rotatedRefresh))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------- logout

    @Test
    void logout_shouldRevokeSessionAndClearCookies() throws Exception {
        init();
        String username = uniqueUsername("logout");
        createUser(username, "Passw0rd!", "RECRUITER", true, true);

        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "Passw0rd!")))
                .andExpect(status().isOk())
                .andReturn();
        Cookie refreshCookie = loginResult.getResponse().getCookie(CookieService.REFRESH_COOKIE);

        mockMvc.perform(post("/api/v1/auth/logout").cookie(refreshCookie))
                .andExpect(status().isOk())
                .andExpect(cookie().maxAge(CookieService.REFRESH_COOKIE, 0));

        // The revoked session's refresh token must now be rejected.
        mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------ change password

    @Test
    void changePassword_withCorrectOldPassword_shouldSucceed() throws Exception {
        init();
        String username = uniqueUsername("changepw");
        User user = createUser(username, "OldPassw0rd!", "RECRUITER", true, true);
        String accessToken = loginAndGetAccessToken(username, "OldPassw0rd!");

        Map<String, String> body = Map.of(
                "oldPassword", "OldPassw0rd!",
                "newPassword", "NewPassw0rd!",
                "confirmPassword", "NewPassw0rd!");

        mockMvc.perform(post("/api/v1/auth/change_password")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());

        // Old sessions are invalidated on password change.
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "NewPassw0rd!")))
                .andExpect(status().isOk());
    }

    @Test
    void changePassword_withWrongOldPassword_shouldFail() throws Exception {
        init();
        String username = uniqueUsername("wrongoldpw");
        createUser(username, "OldPassw0rd!", "RECRUITER", true, true);
        String accessToken = loginAndGetAccessToken(username, "OldPassw0rd!");

        Map<String, String> body = Map.of(
                "oldPassword", "TotallyWrong!",
                "newPassword", "NewPassw0rd!",
                "confirmPassword", "NewPassw0rd!");

        mockMvc.perform(post("/api/v1/auth/change_password")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void changePassword_withMismatchedConfirmation_shouldFail() throws Exception {
        init();
        String username = uniqueUsername("mismatchpw");
        createUser(username, "OldPassw0rd!", "RECRUITER", true, true);
        String accessToken = loginAndGetAccessToken(username, "OldPassw0rd!");

        Map<String, String> body = Map.of(
                "oldPassword", "OldPassw0rd!",
                "newPassword", "NewPassw0rd!",
                "confirmPassword", "SomethingElse!");

        mockMvc.perform(post("/api/v1/auth/change_password")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
    }

    // -------------------------------------------------------------- signup

    @Test
    void signupOneTime_shouldCreateUnverifiedManagementAccount() throws Exception {
        init();
        String tenant = "onetime-" + System.nanoTime();
        String username = uniqueUsername("bootstrap");

        Map<String, String> body = Map.of(
                "tenantId", tenant,
                "username", username,
                "password", "Bootstrap1!",
                "name", "Bootstrap Admin",
                "email", username + "@example.com");

        mockMvc.perform(post("/api/v1/auth/signup-onetime")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());

        User created = userRepository.findByUsername(username).orElseThrow();
        createdUserIds.add(created.getId());
        assertEquals("MANAGEMENT", created.getUserType());
        assertFalse(created.getVerified());

        // A second bootstrap for the SAME tenant must be rejected.
        mockMvc.perform(post("/api/v1/auth/signup-onetime")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "tenantId", tenant, "username", uniqueUsername("bootstrap2"),
                                "password", "Bootstrap1!", "name", "Someone Else",
                                "email", uniqueUsername("bootstrap2") + "@example.com"))))
                .andExpect(status().isConflict());
    }

    @Test
    void signupOneTime_shouldRefuseATenantThatAlreadyHasAccounts() throws Exception {
        init();
        // An existing tenant without a one_time marker (staff created otherwise, or imported data).
        createUser(uniqueUsername("existing"), "Passw0rd!", "RECRUITER", true, true);
        String username = uniqueUsername("takeover");

        mockMvc.perform(post("/api/v1/auth/signup-onetime")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "tenantId", TENANT, "username", username,
                                "password", "Bootstrap1!", "name", "Intruder",
                                "email", username + "@example.com"))))
                .andExpect(status().isConflict());

        assertTrue(userRepository.findByUsername(username).isEmpty());
    }

    // ---------------------------------------------------------------- otp

    @Test
    void otpFlow_generateThenReset_shouldSucceed() throws Exception {
        init();
        String username = uniqueUsername("otpuser");
        User user = createUser(username, "OldPassw0rd!", "RECRUITER", true, true);

        mockMvc.perform(post("/api/v1/auth/generate_otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username, "email", user.getEmail()))))
                .andExpect(status().isOk());

        User refreshed = userRepository.findById(user.getId()).orElseThrow();
        String otp = refreshed.getOtp();
        assertNotNull(otp);

        Map<String, String> resetBody = Map.of(
                "username", username, "otp", otp,
                "newPassword", "BrandNewPassw0rd!", "confirmPassword", "BrandNewPassw0rd!");

        mockMvc.perform(post("/api/v1/auth/reset_password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(resetBody)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, "BrandNewPassw0rd!")))
                .andExpect(status().isOk());
    }

    @Test
    void resetPassword_withWrongOtpThreeTimes_shouldThenLockOutFurtherAttempts() throws Exception {
        init();
        String username = uniqueUsername("otplockout");
        User user = createUser(username, "OldPassw0rd!", "RECRUITER", true, true);

        mockMvc.perform(post("/api/v1/auth/generate_otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username, "email", user.getEmail()))))
                .andExpect(status().isOk());

        User refreshed = userRepository.findById(user.getId()).orElseThrow();
        String correctOtp = refreshed.getOtp();
        String wrongOtp = "000000".equals(correctOtp) ? "111111" : "000000";

        Map<String, String> wrongBody = Map.of(
                "username", username, "otp", wrongOtp,
                "newPassword", "X1!aaaaaaa", "confirmPassword", "X1!aaaaaaa");

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/v1/auth/reset_password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(wrongBody)))
                    .andExpect(status().isBadRequest());
        }

        // A 4th attempt — even with the CORRECT OTP — is now locked out.
        Map<String, String> correctBody = Map.of(
                "username", username, "otp", correctOtp,
                "newPassword", "X1!aaaaaaa", "confirmPassword", "X1!aaaaaaa");
        mockMvc.perform(post("/api/v1/auth/reset_password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(correctBody)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Too many")));
    }

    @Test
    void resetPassword_withExpiredOtp_shouldFail() throws Exception {
        init();
        String username = uniqueUsername("otpexpired");
        User user = createUser(username, "OldPassw0rd!", "RECRUITER", true, true);

        mockMvc.perform(post("/api/v1/auth/generate_otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username, "email", user.getEmail()))))
                .andExpect(status().isOk());

        User refreshed = userRepository.findById(user.getId()).orElseThrow();
        refreshed.setOtpCreatedAt(OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(11));
        userRepository.save(refreshed);

        Map<String, String> body = Map.of(
                "username", username, "otp", refreshed.getOtp(),
                "newPassword", "X1!aaaaaaa", "confirmPassword", "X1!aaaaaaa");

        mockMvc.perform(post("/api/v1/auth/reset_password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("expired")));
    }

    // ------------------------------------------------------------------ util

    private String loginBody(String username, String password) throws Exception {
        return objectMapper.writeValueAsString(Map.of("username", username, "password", password));
    }

    private String loginAndGetAccessToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(username, password)))
                .andExpect(status().isOk())
                .andReturn();
        Cookie accessCookie = result.getResponse().getCookie(CookieService.ACCESS_COOKIE);
        assertNotNull(accessCookie);
        return accessCookie.getValue();
    }
}
