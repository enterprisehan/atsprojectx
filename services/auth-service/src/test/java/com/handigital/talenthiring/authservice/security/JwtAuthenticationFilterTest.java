package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import jakarta.servlet.http.Cookie;

import java.security.PrivateKey;
import java.security.PublicKey;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Exercises the filter against the real protected endpoint ({@code GET
 * /api/v1/users/me}) rather than a diagnostic-only controller, so this test
 * verifies the actual production authorization path.
 */
@SpringBootTest
class JwtAuthenticationFilterTest {

    private MockMvc mockMvc;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PrivateKey jwtPrivateKey;

    @Autowired
    private PublicKey jwtPublicKey;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private Integer testUserId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

        User user = new User();
        user.setTenantId("filter-test-tenant");
        user.setUsername("filtertestuser");
        user.setPassword(passwordEncoder.encode("Password123!"));
        user.setName("Filter Test User");
        user.setEmail("filtertest@example.com");
        user.setUserType("RECRUITER");
        user.setActive(true);
        user.setVerified(true);
        user.setOtpAttempts(0);
        user.setImageDeleted(false);
        testUserId = userRepository.save(user).getId();
    }

    @AfterEach
    void tearDown() {
        if (testUserId != null) {
            userRepository.deleteById(testUserId);
        }
    }

    @Test
    void protectedEndpoint_withoutToken_shouldReturnUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpoint_withInvalidToken_shouldReturnUnauthorized() throws Exception {
        Cookie cookie = new Cookie(CookieService.ACCESS_COOKIE, "invalid.jwt.token");

        mockMvc.perform(get("/api/v1/users/me").cookie(cookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpoint_withValidToken_shouldReturnAuthenticatedUser() throws Exception {
        String token = jwtService.generateAccessToken(testUserId, "filtertestuser", "RECRUITER", "filter-test-tenant");
        Cookie cookie = new Cookie(CookieService.ACCESS_COOKIE, token);

        mockMvc.perform(get("/api/v1/users/me").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("filtertestuser"))
                .andExpect(jsonPath("$.role").value("RECRUITER"))
                .andExpect(jsonPath("$.permissions").isArray());
    }

    @Test
    void protectedEndpoint_withMismatchedTenantHeader_shouldReturnForbidden() throws Exception {
        String token = jwtService.generateAccessToken(testUserId, "filtertestuser", "RECRUITER", "filter-test-tenant");
        Cookie cookie = new Cookie(CookieService.ACCESS_COOKIE, token);

        mockMvc.perform(get("/api/v1/users/me").cookie(cookie).header("X-Tenant-Id", "some-other-tenant"))
                .andExpect(status().isForbidden());
    }

    @Test
    void protectedEndpoint_withExpiredAccessToken_shouldReturnUnauthorized() throws Exception {
        JwtService shortLived = new JwtService(jwtPrivateKey, jwtPublicKey, 0, 0, 0);
        String token = shortLived.generateAccessToken(testUserId, "filtertestuser", "RECRUITER", "filter-test-tenant");
        // 0-minute expiry: the token is already expired by the time the filter validates it.
        Thread.sleep(1000);

        Cookie cookie = new Cookie(CookieService.ACCESS_COOKIE, token);
        mockMvc.perform(get("/api/v1/users/me").cookie(cookie))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedEndpoint_withBearerHeader_shouldAuthenticate() throws Exception {
        // Bearer fallback for Swagger / service-to-service calls (matches
        // Python's dual cookie/header lookup in get_current_user).
        String token = jwtService.generateAccessToken(testUserId, "filtertestuser", "RECRUITER", "filter-test-tenant");

        mockMvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("filtertestuser"));
    }
}
