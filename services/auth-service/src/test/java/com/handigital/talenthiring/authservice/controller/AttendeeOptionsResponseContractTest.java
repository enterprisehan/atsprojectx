package com.handigital.talenthiring.authservice.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.authservice.dto.UserOptionResponse;
import com.handigital.talenthiring.authservice.dto.UserOptionsResponse;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The producer half of the attendee-options contract: interview-service's
 * AuthServiceAttendeeOptionsContractTest parses this same file with its real
 * client. If this fails because the response changed, interview-service must
 * change in the same release, or attendee identity silently stops resolving.
 */
@SpringBootTest
class AttendeeOptionsResponseContractTest {

    private static final Path CONTRACT = Path.of("..", "interview-service", "src", "test", "resources",
            "contracts", "auth-attendee-options.json");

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

    @AfterEach
    void tearDown() {
        createdUserIds.forEach(userRepository::deleteById);
        createdUserIds.clear();
    }

    private JsonNode contract() throws Exception {
        assertTrue(Files.exists(CONTRACT), "Shared contract file is missing: " + CONTRACT);
        return objectMapper.readTree(Files.readString(CONTRACT));
    }

    @Test
    void theResponseDto_serializesExactlyToTheSharedContract() throws Exception {
        UserOptionsResponse response = new UserOptionsResponse(List.of(
                new UserOptionResponse(7, "Ada Panel", "ada.panel", "Ada.Panel@Example.com", true, "Engineering"),
                new UserOptionResponse(8, "Gone Panel", "gone.panel", "gone.panel@example.com", false, null),
                new UserOptionResponse(9, "Twin One", "twin.one", "twin@example.com", true, null),
                new UserOptionResponse(10, "Twin Two", "twin.two", "TWIN@example.com", true, null)), true);

        assertEquals(contract(), objectMapper.readTree(objectMapper.writeValueAsString(response)));
    }

    @Test
    void theRealEndpoint_returnsTheContractsFields() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        String tenant = "attendee-contract-" + System.nanoTime();
        User caller = saveUser(tenant, "RECRUITER");
        saveUser(tenant, "INTERVIEW_PANELIST");
        String token = jwtService.generateAccessToken(caller.getId(), caller.getUsername(), "RECRUITER", tenant);

        String body = mockMvc.perform(get("/api/v1/users/attendee-options").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode actual = objectMapper.readTree(body);
        JsonNode expected = contract();
        assertEquals(fieldNames(expected), fieldNames(actual));
        assertTrue(actual.get("options").size() >= 2);
        assertEquals(fieldNames(expected.get("options").get(0)), fieldNames(actual.get("options").get(0)));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private User saveUser(String tenant, String userType) {
        User user = new User();
        user.setTenantId(tenant);
        user.setUsername("u" + System.nanoTime());
        user.setPassword(passwordEncoder.encode("irrelevant"));
        user.setName("Contract User");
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
}
