package com.handigital.talenthiring.interviewservice.security;

import com.handigital.talenthiring.interviewservice.config.JwtConfig;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks what the filter puts into the SecurityContext for a given request:
 * the principal's fields, the authorities, and that bad tokens leave it empty.
 */
class JwtAuthenticationFilterTest {

    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() throws Exception {
        filter = new JwtAuthenticationFilter(new JwtService(new JwtConfig("").jwtPublicKey()));
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void bearerToken_populatesPrincipalAndAuthorities() throws Exception {
        String token = TestJwtIssuer.accessToken(42, "hm.user", "HIRING_MANAGER", "tenant-a",
                Set.of("interview.feedback", "candidate.view"));

        Authentication authentication = filterWith(bearer(token));

        assertNotNull(authentication);
        AuthenticatedUser user = assertInstanceOf(AuthenticatedUser.class, authentication.getPrincipal());
        assertEquals(Integer.valueOf(42), user.userId());
        assertEquals("hm.user", user.username());
        assertEquals("HIRING_MANAGER", user.userType());
        assertEquals("tenant-a", user.tenantId());
        assertEquals(Set.of("interview.feedback", "candidate.view"), user.permissions());
        assertTrue(user.hasPermission("interview.feedback"));

        Set<GrantedAuthority> authorities = Set.copyOf(authentication.getAuthorities());
        assertEquals(Set.of(new SimpleGrantedAuthority("interview.feedback"),
                new SimpleGrantedAuthority("candidate.view")), authorities);
    }

    @Test
    void userTypeIsNotTurnedIntoAnAuthority() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "admin", "SYSTEM_ADMIN", "tenant-a",
                Set.of("interview.schedule"));

        Authentication authentication = filterWith(bearer(token));

        Set<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());
        assertEquals(Set.of("interview.schedule"), authorities);
    }

    @Test
    void cookieIsPreferredOverAuthorizationHeader() throws Exception {
        String cookieToken = TestJwtIssuer.accessToken(1, "cookie.user", "RECRUITER", "tenant-a", Set.of());
        String headerToken = TestJwtIssuer.accessToken(2, "header.user", "RECRUITER", "tenant-a", Set.of());

        MockHttpServletRequest request = bearer(headerToken);
        request.setCookies(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, cookieToken));

        AuthenticatedUser user = (AuthenticatedUser) filterWith(request).getPrincipal();

        assertEquals(Integer.valueOf(1), user.userId());
        assertEquals("cookie.user", user.username());
    }

    @Test
    void missingTenantId_doesNotAuthenticate() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "user", "RECRUITER", null, Set.of("interview.schedule"));

        assertNull(filterWith(bearer(token)));
    }

    @Test
    void blankTenantId_doesNotAuthenticate() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "user", "RECRUITER", "  ", Set.of("interview.schedule"));

        assertNull(filterWith(bearer(token)));
    }

    @Test
    void invalidToken_doesNotAuthenticate() throws Exception {
        assertNull(filterWith(bearer("not-a-jwt")));
    }

    @Test
    void refreshToken_doesNotAuthenticate() throws Exception {
        assertNull(filterWith(bearer(TestJwtIssuer.refreshToken(1, "tenant-a"))));
    }

    @Test
    void noToken_leavesContextEmpty() throws Exception {
        assertNull(filterWith(new MockHttpServletRequest()));
    }

    private static MockHttpServletRequest bearer(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }

    private Authentication filterWith(MockHttpServletRequest request) throws Exception {
        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        return SecurityContextHolder.getContext().getAuthentication();
    }
}
