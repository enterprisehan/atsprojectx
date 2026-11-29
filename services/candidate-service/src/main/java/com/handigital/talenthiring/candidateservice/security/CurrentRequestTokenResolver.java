package com.handigital.talenthiring.candidateservice.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Optional;

/**
 * Recovers the current caller's raw Auth Service access token, so it can be
 * forwarded (as {@code Authorization: Bearer <token>}) to document-service —
 * which then enforces its own tenant/permission checks against the exact
 * same identity that called candidate-service, never a service account.
 *
 * Mirrors {@link JwtAuthenticationFilter}'s own extraction (cookie first,
 * then Bearer header) so this resolves the same token the filter already
 * validated for the current request. Mirrors application-service's own
 * {@code CurrentRequestTokenResolver}.
 */
@Component
public class CurrentRequestTokenResolver {

    private static final String ACCESS_COOKIE = "auth_access";

    public Optional<String> currentBearerToken() {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return Optional.empty();
        }

        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (ACCESS_COOKIE.equals(cookie.getName())
                        && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                    return Optional.of("Bearer " + cookie.getValue());
                }
            }
        }

        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ") && authorization.length() > 7) {
            return Optional.of(authorization);
        }

        return Optional.empty();
    }

    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        return null;
    }
}
