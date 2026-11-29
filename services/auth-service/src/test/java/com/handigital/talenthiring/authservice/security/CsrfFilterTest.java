package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.core.CookieService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;

import static org.junit.jupiter.api.Assertions.*;

class CsrfFilterTest {

    private final CsrfFilter filter = new CsrfFilter();

    @Test
    void safeMethod_isNeverChecked() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/users/me");
        request.setCookies(new Cookie(CookieService.ACCESS_COOKIE, "token"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus()); // MockFilterChain defaults to 200 when reached
    }

    @Test
    void unsafeMethod_withoutCookieAuth_isNotChecked() throws Exception {
        // No access cookie -> Bearer/service call -> inherently CSRF-safe.
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/users/staff");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }

    @Test
    void unsafeMethod_cookieAuthenticated_withoutCsrfHeader_isRejected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/users/staff");
        request.setCookies(new Cookie(CookieService.ACCESS_COOKIE, "token"),
                new Cookie(CookieService.CSRF_COOKIE, "the-csrf-token"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString().contains("CSRF_TOKEN_INVALID"));
    }

    @Test
    void unsafeMethod_cookieAuthenticated_withMatchingCsrfHeader_isAllowed() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/users/staff");
        request.setCookies(new Cookie(CookieService.ACCESS_COOKIE, "token"),
                new Cookie(CookieService.CSRF_COOKIE, "the-csrf-token"));
        request.addHeader("X-CSRF-Token", "the-csrf-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }

    @Test
    void exemptLoginEndpoint_isNeverChecked_evenWithCookiePresent() throws Exception {
        // A stale access cookie may still be attached; login must not require a
        // CSRF token to replace it.
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setCookies(new Cookie(CookieService.ACCESS_COOKIE, "stale-token"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }
}
