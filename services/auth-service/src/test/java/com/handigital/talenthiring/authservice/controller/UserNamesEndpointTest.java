package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/v1/users/names}: authenticated-only, tenant-scoped id → display
 * name lookup that exposes nothing but id and name.
 */
@SpringBootTest
class UserNamesEndpointTest {

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private final List<Integer> createdUserIds = new ArrayList<>();
    private String tenant;
    private String otherTenant;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        tenant = "names-tenant-" + System.nanoTime();
        otherTenant = "names-other-" + System.nanoTime();
    }

    @AfterEach
    void tearDown() {
        createdUserIds.forEach(userRepository::deleteById);
        createdUserIds.clear();
    }

    private User createUser(String tenantId, String userType, String name) {
        User user = new User();
        user.setTenantId(tenantId);
        user.setUsername("u" + System.nanoTime());
        user.setPassword(passwordEncoder.encode("irrelevant"));
        user.setName(name);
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

    private String tokenFor(User user) {
        return "Bearer " + jwtService.generateAccessToken(
                user.getId(), user.getUsername(), user.getUserType(), user.getTenantId());
    }

    @Test
    void withoutToken_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/users/names").param("ids", "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void recruiterWithoutUserManage_resolvesMultipleIds_inRequestedOrder() throws Exception {
        User caller = createUser(tenant, "RECRUITER", "Asha Rao");
        User hm = createUser(tenant, "HIRING_MANAGER", "Meera Iyer");
        User boss = createUser(tenant, "MANAGEMENT", "Vikram S");

        mockMvc.perform(get("/api/v1/users/names")
                        .param("ids", boss.getId() + "," + hm.getId() + "," + caller.getId())
                        .header("Authorization", tokenFor(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].id").value(boss.getId()))
                .andExpect(jsonPath("$[0].name").value("Vikram S"))
                .andExpect(jsonPath("$[1].id").value(hm.getId()))
                .andExpect(jsonPath("$[1].name").value("Meera Iyer"))
                .andExpect(jsonPath("$[2].name").value("Asha Rao"));
    }

    @Test
    void anotherTenantsIds_areOmitted() throws Exception {
        User caller = createUser(tenant, "MANAGEMENT", "Vikram S");
        User sameTenant = createUser(tenant, "RECRUITER", "Asha Rao");
        User foreign = createUser(otherTenant, "RECRUITER", "Foreign Person");

        mockMvc.perform(get("/api/v1/users/names")
                        .param("ids", sameTenant.getId() + "," + foreign.getId())
                        .header("Authorization", tokenFor(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(sameTenant.getId()))
                .andExpect(jsonPath("$[*].name", containsInAnyOrder("Asha Rao")));
    }

    @Test
    void nonexistentIds_areOmitted_andDuplicatesCollapse() throws Exception {
        User caller = createUser(tenant, "RECRUITER", "Asha Rao");

        mockMvc.perform(get("/api/v1/users/names")
                        .param("ids", caller.getId() + ",2147483000," + caller.getId())
                        .header("Authorization", tokenFor(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(caller.getId()));
    }

    @Test
    void responseCarriesOnlyIdAndName() throws Exception {
        User caller = createUser(tenant, "RECRUITER", "Asha Rao");

        mockMvc.perform(get("/api/v1/users/names")
                        .param("ids", String.valueOf(caller.getId()))
                        .header("Authorization", tokenFor(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].*", hasSize(2)))
                .andExpect(jsonPath("$[0].id").exists())
                .andExpect(jsonPath("$[0].name").exists())
                .andExpect(jsonPath("$[0].username").doesNotExist())
                .andExpect(jsonPath("$[0].email").doesNotExist())
                .andExpect(jsonPath("$[0].password").doesNotExist())
                .andExpect(jsonPath("$[0].userType").doesNotExist())
                .andExpect(jsonPath("$[0].permissions").doesNotExist());
    }

    @Test
    void blankName_fallsBackToUsername() throws Exception {
        User caller = createUser(tenant, "RECRUITER", "Asha Rao");
        User unnamed = createUser(tenant, "RECRUITER", " ");

        mockMvc.perform(get("/api/v1/users/names")
                        .param("ids", String.valueOf(unnamed.getId()))
                        .header("Authorization", tokenFor(caller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value(unnamed.getUsername()));
    }

    @Test
    void missingOrEmptyIds_isBadRequest() throws Exception {
        User caller = createUser(tenant, "RECRUITER", "Asha Rao");

        mockMvc.perform(get("/api/v1/users/names").header("Authorization", tokenFor(caller)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/users/names").param("ids", "").header("Authorization", tokenFor(caller)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void nonNumericIds_isBadRequest() throws Exception {
        User caller = createUser(tenant, "RECRUITER", "Asha Rao");

        mockMvc.perform(get("/api/v1/users/names").param("ids", "1,abc").header("Authorization", tokenFor(caller)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void staffList_stillRequiresUserManage() throws Exception {
        User caller = createUser(tenant, "RECRUITER", "Asha Rao");

        mockMvc.perform(get("/api/v1/users/staff").header("Authorization", tokenFor(caller)))
                .andExpect(status().isForbidden());
    }
}
