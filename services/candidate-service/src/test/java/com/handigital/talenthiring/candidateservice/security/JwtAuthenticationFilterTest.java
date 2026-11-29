package com.handigital.talenthiring.candidateservice.security;

import io.jsonwebtoken.security.SecurityException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Authorities are derived solely from the JWT's {@code permissions} claim
 * (as surfaced on {@link AuthenticatedUser#permissions()}) — {@code userType}
 * is never consulted. See CASE F/G below, which specifically prove that.
 */
@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock
    private JwtService jwtService;

    private JwtAuthenticationFilter filter;

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockFilterChain filterChain;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthenticationFilter(jwtService);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        filterChain = new MockFilterChain();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void doFilter_bearerToken_grantsExactlyTheJwtPermissionsAsAuthorities() throws Exception {
        String token = "valid-token";
        request.addHeader("Authorization", "Bearer " + token);

        AuthenticatedUser user = new AuthenticatedUser(
                1, "manager1", "management", "tenant-a",
                Set.of("candidate.view", "candidate.create", "candidate.edit",
                        "bulk.manage", "candidate.move", "candidate.delete", "candidate.hm_review")
        );
        when(jwtService.validateAndExtractUser(token)).thenReturn(user);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(user);
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactlyInAnyOrder(
                        "candidate.view",
                        "candidate.create",
                        "candidate.edit",
                        "bulk.manage",
                        "candidate.move",
                        "candidate.delete",
                        "candidate.hm_review"
                );

        assertThat(filterChain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void doFilter_cookieToken_grantsExactlyTheJwtPermissionsAsAuthorities() throws Exception {
        String token = "cookie-token";
        request.setCookies(new Cookie("auth_access", token));

        AuthenticatedUser user = new AuthenticatedUser(
                1, "manager1", "management", "tenant-a",
                Set.of("candidate.view", "candidate.create")
        );
        when(jwtService.validateAndExtractUser(token)).thenReturn(user);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(user);
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactlyInAnyOrder("candidate.view", "candidate.create");

        assertThat(filterChain.getRequest()).isNotNull();
    }

    @Test
    void doFilter_emptyPermissions_grantsNoAuthorities() throws Exception {
        String token = "no-permissions-token";
        request.addHeader("Authorization", "Bearer " + token);

        AuthenticatedUser user = new AuthenticatedUser(1, "someone", "recruiter", "tenant-a", Set.of());
        when(jwtService.validateAndExtractUser(token)).thenReturn(user);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities()).isEmpty();

        assertThat(filterChain.getRequest()).isNotNull();
    }

    // -------------------------------------------------------------------
    // CASE E — JWT contains candidate.hm_review -> the authority must be
    // granted. (No live @PreAuthorize("hasAuthority('candidate.hm_review')")
    // endpoint exists yet in Candidate Service to exercise end-to-end — see
    // final report — so this proves the authority is correctly derived and
    // available to be enforced the moment such an endpoint is added.)
    // -------------------------------------------------------------------
    @Test
    void doFilter_caseE_jwtContainsCandidateHmReview_grantsCandidateHmReviewAuthority() throws Exception {
        String token = "hm-review-token";
        request.addHeader("Authorization", "Bearer " + token);

        AuthenticatedUser user = new AuthenticatedUser(
                1, "hm1", "hiring_manager", "tenant-a", Set.of("candidate.hm_review")
        );
        when(jwtService.validateAndExtractUser(token)).thenReturn(user);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly("candidate.hm_review");
    }

    // -------------------------------------------------------------------
    // CASE F — userType alone must never grant a permission.
    // -------------------------------------------------------------------
    @Test
    void doFilter_caseF_managementUserTypeWithoutCandidateViewInPermissions_grantsNoCandidateViewAuthority() throws Exception {
        String token = "management-no-view-token";
        request.addHeader("Authorization", "Bearer " + token);

        // userType says "management" (which under the old hard-coded table
        // always granted candidate.view), but the permissions claim omits it.
        AuthenticatedUser user = new AuthenticatedUser(
                1, "manager1", "management", "tenant-a",
                Set.of("candidate.edit")
        );
        when(jwtService.validateAndExtractUser(token)).thenReturn(user);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly("candidate.edit")
                .doesNotContain("candidate.view");
    }

    // -------------------------------------------------------------------
    // CASE G — an unmapped/custom userType with an explicit permission
    // grant must be honored exactly like any other.
    // -------------------------------------------------------------------
    @Test
    void doFilter_caseG_employeeUserTypeWithCandidateViewInPermissions_grantsCandidateViewAuthority() throws Exception {
        String token = "employee-with-view-token";
        request.addHeader("Authorization", "Bearer " + token);

        // userType "employee" has no entry in the old hard-coded table at
        // all (it would have granted nothing); a tenant-customized role can
        // still explicitly grant candidate.view via the permissions claim.
        AuthenticatedUser user = new AuthenticatedUser(
                1, "emp1", "employee", "tenant-a",
                Set.of("candidate.view")
        );
        when(jwtService.validateAndExtractUser(token)).thenReturn(user);

        filter.doFilter(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getAuthorities())
                .extracting("authority")
                .containsExactly("candidate.view");
    }

    @Test
    void doFilter_invalidToken_returns401AndClearsContextAndDoesNotContinueChain() throws Exception {
        String token = "invalid-token";
        request.addHeader("Authorization", "Bearer " + token);

        when(jwtService.validateAndExtractUser(token))
                .thenThrow(new SecurityException("Invalid JWT signature"));

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).contains("application/json");
        assertThat(response.getContentAsString())
                .isEqualTo("{\"message\":\"Invalid or expired authentication token\"}");

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(filterChain.getRequest()).isNull(); // filter chain was NOT called
    }

    @Test
    void doFilter_expiredToken_returns401AndDoesNotContinueChain() throws Exception {
        String token = "expired-token";
        request.addHeader("Authorization", "Bearer " + token);

        when(jwtService.validateAndExtractUser(token))
                .thenThrow(new SecurityException("JWT expired"));

        filter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(filterChain.getRequest()).isNull();
    }

    @Test
    void doFilter_missingToken_allowsChainToContinueWithoutAuthentication() throws Exception {
        // No cookies, no Authorization header
        filter.doFilter(request, response, filterChain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(filterChain.getRequest()).isNotNull(); // Filter chain continued
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void doFilter_verifiesChainInvokedViaMock() throws Exception {
        AuthenticatedUser user = new AuthenticatedUser(
                1, "recruiter1", "recruiter", "tenant-a", Set.of("candidate.view")
        );
        when(jwtService.validateAndExtractUser("valid-token")).thenReturn(user);

        MockHttpServletRequest mockRequest = new MockHttpServletRequest();
        mockRequest.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse mockResponse = new MockHttpServletResponse();
        FilterChain mockChain = mock(FilterChain.class);

        filter.doFilter(mockRequest, mockResponse, mockChain);

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("candidate.view");

        verify(mockChain).doFilter(mockRequest, mockResponse);
    }
}
