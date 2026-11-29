package com.handigital.talenthiring.notificationservice.security;

import com.handigital.talenthiring.notificationservice.config.OfferServiceKeyConfig.OfferServiceVerificationKey;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.security.KeyPair;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.SCOPE;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.TENANT;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.rsa;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.sign;
import static com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens.validClaims;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * What the filter puts in the security context, observed from inside the
 * filter chain — no endpoint needed.
 */
class ServiceTokenAuthenticationFilterTest {

    private static final KeyPair OFFER_KEYS = rsa(2048);

    private final ServiceTokenAuthenticationFilter filter = new ServiceTokenAuthenticationFilter(
            new ServiceTokenVerifier(new OfferServiceVerificationKey(OFFER_KEYS.getPublic())));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void validBearerToken_setsServicePrincipalWithScopeAuthority() throws Exception {
        UUID eventId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", SecurityConfig.NOTIFICATIONS_PATH);
        request.addHeader("Authorization", "Bearer " + sign(validClaims(eventId), OFFER_KEYS.getPrivate()));

        Authentication authentication = authenticationSeenDownstream(request);

        ServicePrincipal principal = (ServicePrincipal) authentication.getPrincipal();
        assertEquals("offer-service", principal.serviceName());
        assertEquals(TENANT, principal.tenantId());
        assertEquals(eventId, principal.eventId());
        assertNull(authentication.getCredentials());
        assertEquals(List.of("SCOPE_" + SCOPE),
                authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList());
    }

    @Test
    void invalidToken_leavesTheRequestUnauthenticated() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", SecurityConfig.NOTIFICATIONS_PATH);
        request.addHeader("Authorization", "Bearer " + sign(validClaims(UUID.randomUUID()), rsa(2048).getPrivate()));

        assertNull(authenticationSeenDownstream(request));
    }

    @Test
    void validTokenOutsideTheAuthorizationHeader_isIgnored() throws Exception {
        String valid = sign(validClaims(UUID.randomUUID()), OFFER_KEYS.getPrivate());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", SecurityConfig.NOTIFICATIONS_PATH);
        request.setCookies(new Cookie("auth_access", valid));
        request.addParameter("token", valid);

        assertNull(authenticationSeenDownstream(request));
    }

    @Test
    void anyPreExistingAuthentication_isClearedFirst() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("leftover", null, List.of()));

        assertNull(authenticationSeenDownstream(
                new MockHttpServletRequest("POST", SecurityConfig.NOTIFICATIONS_PATH)));
    }

    private Authentication authenticationSeenDownstream(MockHttpServletRequest request) throws Exception {
        AtomicReference<Authentication> seen = new AtomicReference<>();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                seen.set(SecurityContextHolder.getContext().getAuthentication());
            }
        };
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        return seen.get();
    }
}
