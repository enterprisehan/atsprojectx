package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.entity.User;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The two facts the P1 permission-split release relies on
 * (docs/deployment/P1_PERMISSION_SPLIT_RUNBOOK.md §2):
 * <ol>
 *   <li>the access-token lifetime follows AUTH_JWT_ACCESS_TOKEN_EXPIRATION_MINUTES
 *       (here 5 minutes), for login and refresh alike;</li>
 *   <li>a refresh re-reads the role, so a grant revoked in role_defs is gone
 *       from the very next access token while the session stays signed in.</li>
 * </ol>
 */
@SpringBootTest(properties = "auth.jwt.access-token-expiration-minutes=5")
class TokenLifetimeAndPermissionRefreshTest {

    private static final String PASSWORD = "Passw0rd!";
    private static final long FIVE_MINUTES_SECONDS = 5 * 60;

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private PermissionService permissionService;

    private MockMvc mockMvc;
    private final List<Integer> createdUserIds = new ArrayList<>();
    private String tenant;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        // Own tenant per test, so changing its built-in panelist role affects nothing else.
        tenant = "token-lifetime-" + System.nanoTime();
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

    @Test
    void loginAndRefresh_issueAccessTokensWithTheConfiguredFiveMinuteLifetime() throws Exception {
        User user = createUser("RECRUITER");
        MvcResult login = login(user);

        Claims loginClaims = accessClaims(login);
        assertEquals(FIVE_MINUTES_SECONDS, lifetimeSeconds(loginClaims));

        Claims refreshClaims = accessClaims(refresh(login));
        assertEquals(FIVE_MINUTES_SECONDS, lifetimeSeconds(refreshClaims));
    }

    @Test
    void refresh_dropsAGrantRevokedAfterLogin_andKeepsTheSessionSignedIn() throws Exception {
        User panelist = createUser("INTERVIEW_PANELIST");
        permissionService.ensureLoaded(tenant);
        // The panelist role as it was before V10: Calendar still granted scheduling.
        permissionService.updateRole(tenant, "INTERVIEW_PANELIST", "Interview Panelist", null,
                List.of("dashboard", "candidates", "calendar", "interview_feedback", "candidate_portal"), false);

        MvcResult login = login(panelist);
        assertTrue(permissions(accessClaims(login)).contains("interview.schedule"),
                "precondition: the login token carries the grant that is about to be revoked");

        // What V10 does to the built-in panelist: Calendar (scheduling) removed.
        permissionService.updateRole(tenant, "INTERVIEW_PANELIST", "Interview Panelist", null,
                List.of("dashboard", "candidates", "interview_feedback", "candidate_portal"), false);

        Set<String> refreshed = permissions(accessClaims(refresh(login)));
        assertFalse(refreshed.contains("interview.schedule"), "the refreshed token must not keep a revoked grant");
        assertTrue(refreshed.contains("interview.feedback"));
        assertTrue(refreshed.contains("candidate.view"));
        assertEquals(permissionService.permissionsFor(tenant, "INTERVIEW_PANELIST"), refreshed);
    }

    // ---------------------------------------------------------------- helpers

    private User createUser(String role) {
        String username = role.toLowerCase() + "_" + System.nanoTime();
        User user = new User();
        user.setTenantId(tenant);
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(PASSWORD));
        user.setName("Display " + username);
        user.setEmail(username + "@example.com");
        user.setUserType(role);
        user.setActive(true);
        user.setVerified(true);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        User saved = userRepository.save(user);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private MvcResult login(User user) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user.getUsername() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
    }

    private MvcResult refresh(MvcResult login) throws Exception {
        Cookie refreshCookie = login.getResponse().getCookie(CookieService.REFRESH_COOKIE);
        assertNotNull(refreshCookie);
        return mockMvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie))
                .andExpect(status().isOk())
                .andReturn();
    }

    private Claims accessClaims(MvcResult result) {
        Cookie access = result.getResponse().getCookie(CookieService.ACCESS_COOKIE);
        assertNotNull(access);
        return jwtService.validateToken(access.getValue(), "access");
    }

    private static long lifetimeSeconds(Claims claims) {
        return (claims.getExpiration().getTime() - claims.getIssuedAt().getTime()) / 1000;
    }

    @SuppressWarnings("unchecked")
    private static Set<String> permissions(Claims claims) {
        return Set.copyOf(claims.get("permissions", List.class));
    }
}
