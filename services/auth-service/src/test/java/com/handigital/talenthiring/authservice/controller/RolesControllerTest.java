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

@SpringBootTest
class RolesControllerTest {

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
        user.setUsername("r" + System.nanoTime());
        user.setPassword(passwordEncoder.encode("irrelevant"));
        user.setName("Roles Test User");
        user.setEmail("roles" + System.nanoTime() + "@example.com");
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
    void listRoles_asInterviewer_isForbidden() throws Exception {
        init();
        String token = createAndToken("roles-ctrl-1-" + System.nanoTime(), "INTERVIEW_PANELIST");

        mockMvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void listRoles_asManagement_returnsBuiltInRoles() throws Exception {
        init();
        String token = createAndToken("roles-ctrl-2-" + System.nanoTime(), "MANAGEMENT");

        mockMvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name=='RECRUITER')]").exists());
    }

    @Test
    void createRole_thenDeleteIt_succeeds() throws Exception {
        init();
        String token = createAndToken("roles-ctrl-3-" + System.nanoTime(), "MANAGEMENT");

        Map<String, Object> body = Map.of(
                "name", "shift_lead", "label", "Shift Lead", "description", "",
                "modules", List.of("dashboard", "candidates"), "admin", false);

        mockMvc.perform(post("/api/v1/roles")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("shift_lead"))
                .andExpect(jsonPath("$.permissions", org.hamcrest.Matchers.hasItem("candidate.view")));

        mockMvc.perform(delete("/api/v1/roles/shift_lead").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
    }

    @Test
    void deleteBuiltInRole_isRejected() throws Exception {
        init();
        String token = createAndToken("roles-ctrl-4-" + System.nanoTime(), "MANAGEMENT");

        // Ensure the built-ins are seeded for this tenant first.
        mockMvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/roles/RECRUITER").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }
}
