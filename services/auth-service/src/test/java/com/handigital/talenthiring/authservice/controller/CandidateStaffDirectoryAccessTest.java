package com.handigital.talenthiring.authservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Candidate-portal accounts (userType CANDIDATE) against the staff directory,
 * through the real security filter chain (which re-loads the caller from the
 * database): no staff names, emails or avatars, but /users/me, their own avatar
 * and change_password still work.
 */
@SpringBootTest
class CandidateStaffDirectoryAccessTest {

    /** A minimal PNG (signature + IHDR start): enough for the avatar MIME sniffing. */
    private static final String PNG_BASE64 = Base64.getEncoder().encodeToString(new byte[]{
            (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R', 0, 0, 0, 1});

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<Integer> createdUserIds = new ArrayList<>();

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private MockMvc mockMvc;
    private String tenant;
    private User staff;
    private User candidate;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        tenant = "candidate-directory-" + System.nanoTime();
        staff = createUser(tenant, "RECRUITER");
        candidate = createUser(tenant, "CANDIDATE");
    }

    @AfterEach
    void tearDown() {
        createdUserIds.forEach(userRepository::deleteById);
        createdUserIds.clear();
    }

    private User createUser(String tenantId, String userType) {
        User user = new User();
        user.setTenantId(tenantId);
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

    private void uploadAvatar(User owner) throws Exception {
        Map<String, Object> body = Map.of("image", PNG_BASE64, "filename", "me.png", "imageDeleteStatus", false);
        mockMvc.perform(post("/api/v1/users/{id}/image", owner.getId())
                        .header("Authorization", bearer(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    // ---------- staff directory: candidates forbidden ----------

    @ParameterizedTest(name = "candidate GET {0} -> 403")
    @ValueSource(strings = {
            "/api/v1/users/recruiters",
            "/api/v1/users/names",
            "/api/v1/users/recruiter-options",
            "/api/v1/users/hiring-manager-options",
            "/api/v1/users/attendee-options"
    })
    void candidate_isForbiddenFromTheStaffDirectory(String path) throws Exception {
        String query = path.endsWith("/names") ? "?ids=" + staff.getId() : "?department=Annotation";

        mockMvc.perform(get(path + query).header("Authorization", bearer(candidate)))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "staff GET {0} -> 200")
    @ValueSource(strings = {
            "/api/v1/users/recruiters",
            "/api/v1/users/names",
            "/api/v1/users/recruiter-options",
            "/api/v1/users/hiring-manager-options",
            "/api/v1/users/attendee-options"
    })
    void staff_stillReadTheStaffDirectory(String path) throws Exception {
        String query = path.endsWith("/names") ? "?ids=" + staff.getId() : "";

        mockMvc.perform(get(path + query).header("Authorization", bearer(staff)))
                .andExpect(status().isOk());
    }

    @Test
    void staffDirectory_staysTenantScopedAndExcludesCandidates() throws Exception {
        User otherTenantRecruiter = createUser("candidate-directory-other-" + System.nanoTime(), "RECRUITER");

        mockMvc.perform(get("/api/v1/users/recruiter-options").header("Authorization", bearer(staff)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.options[*].id", hasItem(staff.getId())))
                .andExpect(jsonPath("$.options[*].id", not(hasItem(otherTenantRecruiter.getId()))))
                .andExpect(jsonPath("$.options[*].id", not(hasItem(candidate.getId()))));
    }

    @ParameterizedTest(name = "no token GET {0} -> 401")
    @ValueSource(strings = {"/api/v1/users/recruiters", "/api/v1/users/names", "/api/v1/users/recruiter-options",
            "/api/v1/users/hiring-manager-options", "/api/v1/users/attendee-options", "/api/v1/users/1/image"})
    void unauthenticated_stillGets401(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
    }

    // ---------- avatars ----------

    @Test
    void candidate_cannotReadAnotherUsersAvatar() throws Exception {
        uploadAvatar(staff);

        mockMvc.perform(get("/api/v1/users/{id}/image", staff.getId()).header("Authorization", bearer(candidate)))
                .andExpect(status().isForbidden());
    }

    @Test
    void candidate_canReadItsOwnAvatar_andStaffCanReadAnyAvatarInTheTenant() throws Exception {
        uploadAvatar(candidate);
        uploadAvatar(staff);

        mockMvc.perform(get("/api/v1/users/{id}/image", candidate.getId()).header("Authorization", bearer(candidate)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users/{id}/image", candidate.getId()).header("Authorization", bearer(staff)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/users/{id}/image", staff.getId()).header("Authorization", bearer(staff)))
                .andExpect(status().isOk());
    }

    // ---------- what candidates keep ----------

    @Test
    void candidate_keepsUsersMe() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header("Authorization", bearer(candidate)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value(candidate.getId()))
                .andExpect(jsonPath("$.role").value("CANDIDATE"));
    }

    @Test
    void candidate_keepsChangePassword() throws Exception {
        Map<String, Object> body = Map.of(
                "oldPassword", "irrelevant", "newPassword", "a-new-password", "confirmPassword", "a-new-password");

        mockMvc.perform(post("/api/v1/auth/change_password")
                        .header("Authorization", bearer(candidate))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }
}
