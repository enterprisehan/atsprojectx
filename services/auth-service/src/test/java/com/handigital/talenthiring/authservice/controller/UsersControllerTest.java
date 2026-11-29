package com.handigital.talenthiring.authservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * RBAC enforcement (401 vs 403, ticket §13) and cross-tenant isolation (ticket
 * §14) at the HTTP layer.
 */
@SpringBootTest
class UsersControllerTest {

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private final List<Integer> createdUserIds = new ArrayList<>();

    private void init() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    @AfterEach
    void tearDown() {
        createdUserIds.forEach(userRepository::deleteById);
        createdUserIds.clear();
    }

    private String createAndToken(String tenant, String userType) {
        User user = new User();
        user.setTenantId(tenant);
        user.setUsername("u" + System.nanoTime());
        user.setPassword(passwordEncoder.encode("irrelevant"));
        user.setName("Test User");
        user.setEmail("u" + System.nanoTime() + "@example.com");
        user.setUserType(userType);
        user.setActive(true);
        user.setVerified(true);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        User saved = userRepository.save(user);
        createdUserIds.add(saved.getId());
        return jwtService.generateAccessToken(saved.getId(), saved.getUsername(), userType, tenant);
    }

    @Test
    void me_withoutToken_returnsUnauthorized() throws Exception {
        init();
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void staffList_asRecruiter_isForbidden_notUnauthorized() throws Exception {
        init();
        String token = createAndToken("users-ctrl-test-1", "RECRUITER");

        // Authenticated (would be 200 on /me) but lacking user.manage -> 403, never 401.
        mockMvc.perform(get("/api/v1/users/staff").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void staffList_asManagement_isAllowed() throws Exception {
        init();
        String token = createAndToken("users-ctrl-test-2", "MANAGEMENT");

        mockMvc.perform(get("/api/v1/users/staff").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void staffList_isScopedToCallersOwnTenant() throws Exception {
        init();
        String tenantA = "users-ctrl-tenant-a-" + System.nanoTime();
        String tenantB = "users-ctrl-tenant-b-" + System.nanoTime();

        String tokenA = createAndToken(tenantA, "MANAGEMENT");
        createAndToken(tenantB, "RECRUITER"); // a staff member that belongs to tenant B only

        mockMvc.perform(get("/api/v1/users/staff").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", org.hamcrest.Matchers.hasSize(1))); // only tenant A's own management account
    }

    @Test
    void deactivate_targetingAnotherTenantsUser_returnsNotFound() throws Exception {
        init();
        String tenantA = "users-ctrl-deact-a-" + System.nanoTime();
        String tenantB = "users-ctrl-deact-b-" + System.nanoTime();

        String tokenA = createAndToken(tenantA, "MANAGEMENT");

        User tenantBUser = new User();
        tenantBUser.setTenantId(tenantB);
        tenantBUser.setUsername("crosstenant" + System.nanoTime());
        tenantBUser.setPassword(passwordEncoder.encode("irrelevant"));
        tenantBUser.setName("Cross Tenant");
        tenantBUser.setEmail("crosstenant@example.com");
        tenantBUser.setUserType("RECRUITER");
        tenantBUser.setActive(true);
        tenantBUser.setVerified(true);
        tenantBUser.setOtpAttempts(0);
        tenantBUser.setImageDeleted(false);
        User savedB = userRepository.save(tenantBUser);
        createdUserIds.add(savedB.getId());

        Map<String, Object> body = Map.of("userName", savedB.getUsername(), "userStatus", false);

        mockMvc.perform(post("/api/v1/users/deactivate")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isNotFound());
    }

    @Test
    void uploadImage_asAnotherUser_isForbidden() throws Exception {
        init();
        String tenant = "users-ctrl-image-" + System.nanoTime();
        String tokenA = createAndToken(tenant, "RECRUITER");

        User other = new User();
        other.setTenantId(tenant);
        other.setUsername("other" + System.nanoTime());
        other.setPassword(passwordEncoder.encode("irrelevant"));
        other.setName("Other User");
        other.setEmail("other@example.com");
        other.setUserType("RECRUITER");
        other.setActive(true);
        other.setVerified(true);
        other.setOtpAttempts(0);
        other.setImageDeleted(false);
        User savedOther = userRepository.save(other);
        createdUserIds.add(savedOther.getId());

        Map<String, Object> body = Map.of("image", "aGVsbG8=", "filename", "a.png", "imageDeleteStatus", false);

        mockMvc.perform(post("/api/v1/users/" + savedOther.getId() + "/image")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isForbidden());
    }

    @Test
    void recruiterAndHiringManagerOptions_includeUserIdAndTenantScope() throws Exception {
        init();
        String tenant = "users-ctrl-opts-" + System.nanoTime();
        String token = createAndToken(tenant, "RECRUITER");

        User hm = new User();
        hm.setTenantId(tenant);
        hm.setUsername("hm" + System.nanoTime());
        hm.setPassword(passwordEncoder.encode("irrelevant"));
        hm.setName("HM User");
        hm.setEmail("hm@example.com");
        hm.setUserType("HIRING_MANAGER");
        hm.setActive(true);
        hm.setVerified(true);
        hm.setOtpAttempts(0);
        hm.setImageDeleted(false);
        User savedHm = userRepository.save(hm);
        createdUserIds.add(savedHm.getId());

        mockMvc.perform(get("/api/v1/users/recruiter-options").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.options[0].id").exists())
                .andExpect(jsonPath("$.options[0].id").isNumber());

        mockMvc.perform(get("/api/v1/users/hiring-manager-options").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.options[0].id").value(savedHm.getId()))
                .andExpect(jsonPath("$.options[0].username").value(savedHm.getUsername()));
    }
}

