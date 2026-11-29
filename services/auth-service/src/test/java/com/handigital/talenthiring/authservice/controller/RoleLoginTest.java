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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.util.Map;
import java.util.Set;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login + /users/me for every built-in staff role, with the role strings Auth
 * Service actually stores (the canonical uppercase names). Pins the identity contract the other
 * services rely on: JWT sub = user ID, userType = the stored role name,
 * permissions = the role's derived set, and /users/me carries the display
 * name (used by application-service work queues). Real DB (P0-1).
 */
@SpringBootTest
class RoleLoginTest {

    private static final String TENANT = "role-login-test";
    private static final String PASSWORD = "Passw0rd!";

    /** Permissions each role must / must not carry, beyond "equals the derived set". */
    private static final Map<String, Set<String>> MUST_HAVE = Map.of(
            "RECRUITER", Set.of("candidate.view", "candidate.edit", "candidate.screen",
                    "candidate.move", "interview.schedule", "interview.feedback", "bulk.manage"),
            "HIRING_MANAGER", Set.of("candidate.view", "candidate.hm_review", "job.approve",
                    "candidate.move", "interview.schedule", "interview.feedback"),
            "INTERVIEW_PANELIST", Set.of("candidate.view", "interview.feedback"),
            "MANAGEMENT", Set.of("job.manage", "user.manage", "candidate.hm_review", "bulk.manage"));
    // P1: a recruiter cannot take hiring-manager decisions, and a panelist can
    // neither schedule interviews nor hold / drop / mark duplicate.
    private static final Map<String, Set<String>> MUST_NOT_HAVE = Map.of(
            "RECRUITER", Set.of("job.manage", "user.manage", "candidate.hm_review"),
            "HIRING_MANAGER", Set.of("job.manage", "user.manage", "bulk.manage"),
            "INTERVIEW_PANELIST", Set.of("job.manage", "candidate.hm_review", "candidate.screen",
                    "interview.schedule", "candidate.move"),
            "MANAGEMENT", Set.of());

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

    @BeforeEach
    void setUp() {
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

    @ParameterizedTest
    @ValueSource(strings = {"RECRUITER", "HIRING_MANAGER", "INTERVIEW_PANELIST", "MANAGEMENT"})
    void loginIssuesSessionCookiesAndCanonicalRoleClaims(String role) throws Exception {
        User user = createUser(role);

        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user.getUsername() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(user.getId()))
                .andReturn();

        Cookie access = login.getResponse().getCookie(CookieService.ACCESS_COOKIE);
        assertNotNull(access);
        assertTrue(access.isHttpOnly());
        assertNotNull(login.getResponse().getCookie(CookieService.REFRESH_COOKIE));
        assertNotNull(login.getResponse().getCookie(CookieService.CSRF_COOKIE));

        Claims claims = jwtService.validateToken(access.getValue(), "access");
        assertEquals(String.valueOf(user.getId()), claims.getSubject());
        assertEquals(role, claims.get("userType", String.class));
        assertEquals(TENANT, claims.get("tenantId", String.class));

        @SuppressWarnings("unchecked")
        Set<String> permissions = Set.copyOf(claims.get("permissions", List.class));
        assertEquals(permissionService.permissionsFor(TENANT, role), permissions);
        assertTrue(permissions.containsAll(MUST_HAVE.get(role)), role + " is missing " + MUST_HAVE.get(role));
        MUST_NOT_HAVE.get(role).forEach(p -> assertFalse(permissions.contains(p), role + " must not hold " + p));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RECRUITER", "HIRING_MANAGER", "INTERVIEW_PANELIST", "MANAGEMENT"})
    void usersMe_returnsTheDisplayNameRoleAndPermissions(String role) throws Exception {
        User user = createUser(role);
        String access = login(user.getUsername());

        mockMvc.perform(get("/api/v1/users/me").cookie(new Cookie(CookieService.ACCESS_COOKIE, access)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(user.getId()))
                .andExpect(jsonPath("$.user.username").value(user.getUsername()))
                .andExpect(jsonPath("$.user.name").value(user.getName()))
                .andExpect(jsonPath("$.user.userType").value(role))
                .andExpect(jsonPath("$.user.tenantId").value(TENANT))
                .andExpect(jsonPath("$.role").value(role))
                .andExpect(jsonPath("$.permissions",
                        containsInAnyOrder(permissionService.permissionsFor(TENANT, role).toArray())));
    }

    private User createUser(String role) {
        String username = role + "_" + System.nanoTime();
        User user = new User();
        user.setTenantId(TENANT);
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

    private String login(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getCookie(CookieService.ACCESS_COOKIE).getValue();
    }
}
