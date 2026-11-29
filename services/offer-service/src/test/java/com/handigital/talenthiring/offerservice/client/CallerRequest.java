package com.handigital.talenthiring.offerservice.client;

import com.handigital.talenthiring.offerservice.security.JwtAuthenticationFilter;
import jakarta.servlet.http.Cookie;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Binds a fake inbound request to the current thread, the way the servlet
 * container does for a real call, so CurrentRequestTokenResolver sees the
 * caller's token exactly as it would in production.
 */
final class CallerRequest {

    static final String CALLER_TOKEN = "caller-access-jwt";
    static final String CALLER_BEARER = "Bearer " + CALLER_TOKEN;

    private CallerRequest() {
    }

    static void withAccessCookie(String token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(JwtAuthenticationFilter.ACCESS_COOKIE, token));
        bind(request);
    }

    static void withAuthorizationHeader(String headerValue) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", headerValue);
        bind(request);
    }

    static void withoutToken() {
        bind(new MockHttpServletRequest());
    }

    static void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private static void bind(MockHttpServletRequest request) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }
}
