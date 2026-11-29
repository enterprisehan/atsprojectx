package com.handigital.talenthiring.authservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.permissions.Modules;
import com.handigital.talenthiring.authservice.permissions.Perm;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.service.PermissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Staff-only operations against a candidate-portal account (userType CANDIDATE)
 * whose tenant role was MISTAKENLY granted every module with admin status, so it
 * holds user.manage, candidate.screen and the rest: every staff-only operation
 * is still refused, and changes nothing. Staff keep their access. Through the
 * real security filter chain, which re-derives permissions from the database.
 */
@SpringBootTest
class CandidateStaffWriteAccessTest {

    /** A minimal PNG (signature + IHDR start): enough for the avatar MIME sniffing. */
    private static final String PNG_BASE64 = Base64.getEncoder().encodeToString(new byte[]{
            (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R', 0, 0, 0, 1});

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<Integer> createdUserIds = new ArrayList<>();

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtService jwtService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PermissionService permissionService;

    private MockMvc mockMvc;
    private String tenant;
    private User admin;
    private User recruiter;
    private User candidate;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        tenant = "candidate-writes-" + System.nanoTime();
        admin = createUser("SYSTEM_ADMIN");
        recruiter = createUser("RECRUITER");
        candidate = createUser("CANDIDATE");

        // The misconfiguration under test: the tenant's CANDIDATE role made admin with every module.
        permissionService.updateRole(tenant, "CANDIDATE", "Candidate", "over-granted by mistake",
                Modules.ALL_MODULE_KEYS, true);
        assertThat(permissionService.permissionsFor(tenant, "CANDIDATE"))
                .contains(Perm.USER_MANAGE, Perm.CAND_SCREEN, Perm.CAND_CREATE);
    }

    @AfterEach
    void tearDown() {
        createdUserIds.forEach(userRepository::deleteById);
        createdUserIds.clear();
    }

    private User createUser(String userType) {
        User user = new User();
        user.setTenantId(tenant);
        user.setUsername("u" + System.nanoTime());
        user.setPassword(passwordEncoder.encode("irrelevant"));
        user.setName(userType + " Person");
        user.setEmail("u" + System.nanoTime() + "@example.com");
        user.setUserType(userType);
        user.setActive(true);
        user.setVerified(true);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        User saved = userRepository.save(user);
        createdUserIds.add(saved.getId());
        return saved;
    }

    private String bearer(User user) {
        return "Bearer " + jwtService.generateAccessToken(user.getId(), user.getUsername(), user.getUserType(), tenant);
    }

    private String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    /** Every staff-only operation, each with a VALID body so a 403 is the authorization decision. */
    private List<Object[]> staffOnlyCalls() throws Exception {
        Map<String, Object> newStaff = Map.of("username", "new" + System.nanoTime(), "name", "New Staff",
                "email", "new" + System.nanoTime() + "@example.com", "userType", "RECRUITER",
                "password", "s3cret-password");
        Map<String, Object> role = new LinkedHashMap<>();
        role.put("name", "EXTRA");
        role.put("label", "Extra");
        role.put("modules", List.of("users"));
        role.put("admin", true);
        Map<String, Object> image = Map.of("image", PNG_BASE64, "filename", "x.png", "imageDeleteStatus", false);
        return List.of(
                new Object[]{HttpMethod.GET, "/api/v1/users/staff", null},
                new Object[]{HttpMethod.POST, "/api/v1/users/staff", json(newStaff)},
                new Object[]{HttpMethod.PATCH, "/api/v1/users/staff/" + recruiter.getId(), json(Map.of("department", "Sales"))},
                new Object[]{HttpMethod.POST, "/api/v1/users/disable",
                        json(Map.of("userName", recruiter.getUsername(), "userStatus", false))},
                new Object[]{HttpMethod.POST, "/api/v1/users/active", json(Map.of("userName", recruiter.getUsername()))},
                new Object[]{HttpMethod.POST, "/api/v1/users/deactivate",
                        json(Map.of("userName", recruiter.getUsername(), "userStatus", false))},
                new Object[]{HttpMethod.POST, "/api/v1/users/" + recruiter.getId() + "/image", json(image)},
                new Object[]{HttpMethod.POST, "/api/v1/users/" + recruiter.getId() + "/image/delete",
                        json(Map.of("imageDeleteStatus", true))},
                new Object[]{HttpMethod.POST, "/api/v1/auth/signup", json(Map.of("username", "s" + System.nanoTime(),
                        "name", "Signup", "email", "s" + System.nanoTime() + "@example.com", "userType", "RECRUITER"))},
                new Object[]{HttpMethod.POST, "/api/v1/auth/candidate/provision", json(Map.of("candidateId", 4242,
                        "email", "c" + System.nanoTime() + "@example.com", "name", "Cand", "tenantId", tenant))},
                new Object[]{HttpMethod.POST, "/api/v1/auth/candidate/" + candidate.getId() + "/activation/revoke", null},
                new Object[]{HttpMethod.GET, "/api/v1/roles", null},
                new Object[]{HttpMethod.GET, "/api/v1/roles/modules", null},
                new Object[]{HttpMethod.POST, "/api/v1/roles", json(role)},
                new Object[]{HttpMethod.PUT, "/api/v1/roles/RECRUITER", json(role)},
                new Object[]{HttpMethod.DELETE, "/api/v1/roles/RECRUITER", null});
    }

    @Test
    void overGrantedCandidate_isRefusedEveryStaffOnlyOperation_andChangesNothing() throws Exception {
        long usersBefore = userRepository.count();

        for (Object[] call : staffOnlyCalls()) {
            var builder = request((HttpMethod) call[0], (String) call[1])
                    .header("Authorization", bearer(candidate))
                    .contentType(MediaType.APPLICATION_JSON);
            if (call[2] != null) {
                builder.content((String) call[2]);
            }
            int status = mockMvc.perform(builder).andReturn().getResponse().getStatus();
            assertThat(status).as("%s %s", call[0], call[1]).isEqualTo(403);
        }

        User unchanged = userRepository.findById(recruiter.getId()).orElseThrow();
        assertThat(unchanged.getActive()).isTrue();
        assertThat(unchanged.getVerified()).isTrue();
        assertThat(unchanged.getDepartment()).isNull();
        assertThat(userRepository.count()).isEqualTo(usersBefore);
        assertThat(permissionService.roleExists(tenant, "EXTRA")).isFalse();
        assertThat(permissionService.roleExists(tenant, "RECRUITER")).isTrue();
    }

    @Test
    void candidateUserType_isMatchedCaseInsensitively() throws Exception {
        User lowerCase = createUser("candidate");
        permissionService.createRole(tenant, "candidate", "candidate", "over-granted", Modules.ALL_MODULE_KEYS, true);

        mockMvc.perform(get("/api/v1/users/staff").header("Authorization", bearer(lowerCase)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/roles").header("Authorization", bearer(lowerCase)))
                .andExpect(status().isForbidden());
    }

    @Test
    void candidate_stillManagesItsOwnAvatar() throws Exception {
        Map<String, Object> image = Map.of("image", PNG_BASE64, "filename", "me.png", "imageDeleteStatus", false);
        mockMvc.perform(post("/api/v1/users/{id}/image", candidate.getId())
                        .header("Authorization", bearer(candidate))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(image)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/{id}/image/delete", candidate.getId())
                        .header("Authorization", bearer(candidate))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("imageDeleteStatus", true))))
                .andExpect(status().isOk());
    }

    // ---------- staff keep their access ----------

    @Test
    void staffWithUserManage_stillPerformsStaffOperations() throws Exception {
        mockMvc.perform(get("/api/v1/users/staff").header("Authorization", bearer(admin)))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/users/staff/{id}", recruiter.getId())
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("department", "Sales"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.department").value("Sales"));
        mockMvc.perform(post("/api/v1/users/active")
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userName", recruiter.getUsername()))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/disable")
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("userName", recruiter.getUsername(), "userStatus", false))))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(recruiter.getId()).orElseThrow().getVerified()).isFalse();
        mockMvc.perform(get("/api/v1/roles").header("Authorization", bearer(admin)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/users/{id}/image", candidate.getId())
                        .header("Authorization", bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("image", PNG_BASE64, "filename", "c.png", "imageDeleteStatus", false))))
                .andExpect(status().isOk());
    }

    @Test
    void staffWithoutUserManage_isStillRefused() throws Exception {
        mockMvc.perform(get("/api/v1/users/staff").header("Authorization", bearer(recruiter)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/roles").header("Authorization", bearer(recruiter)))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticated_stillGets401() throws Exception {
        mockMvc.perform(get("/api/v1/users/staff")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/roles")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("username", "x", "name", "x", "email", "x@example.com", "userType", "RECRUITER"))))
                .andExpect(status().isUnauthorized());
    }
}
