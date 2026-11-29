package com.handigital.talenthiring.authservice.core;

import com.handigital.talenthiring.authservice.config.BundledKeyPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

/**
 * HttpOnly auth cookies — direct port of Python's {@code app/core/cookies.py}.
 *
 * The access token ships as an HttpOnly cookie so XSS on the SPA cannot read it
 * (never localStorage). A second, deliberately *readable* cookie carries a CSRF
 * token that pairs with {@link com.handigital.talenthiring.authservice.security.CsrfFilter}'s
 * double-submit check.
 */
@Component
public class CookieService {

    public static final String ACCESS_COOKIE = "auth_access";
    public static final String REFRESH_COOKIE = "auth_refresh";
    public static final String CSRF_COOKIE = "auth_csrf";

    static final Set<String> ALLOWED_SAME_SITE = Set.of("Strict", "Lax", "None");

    /** Scoped to the API so the cookie never rides along with static assets. */
    public static final String ACCESS_PATH = "/api";
    /** The long-lived credential is scoped to the one endpoint that consumes it. */
    public static final String REFRESH_PATH = "/api/v1/auth/refresh";

    private final boolean secure;
    private final String sameSite;
    private final long accessTokenExpireSeconds;
    private final long refreshTokenExpireSeconds;
    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * {@code Secure} is ON by default, whatever the active profiles are called. Only an
     * explicit development deployment ({@code AUTH_INSECURE_DEVELOPMENT_MODE=true}, see
     * {@link BundledKeyPolicy}) defaults it off, because local dev serves plain http:// where
     * a Secure cookie is dropped (browsers accept Secure cookies from http://localhost, so the
     * Docker/k8s local stacks keep working with the default).
     * {@code AUTH_COOKIE_SECURE=true} always works; {@code AUTH_COOKIE_SECURE=false} is refused
     * at startup unless development mode is enabled. Earlier versions made cookies Secure only
     * under a {@code prod}/{@code production} profile, so any other profile name shipped
     * insecure session cookies. HttpOnly (access, refresh) and SameSite are unchanged.
     */
    public CookieService(
            @Value("${auth.cookie.secure:#{null}}") Boolean cookieSecureOverride,
            Environment environment,
            @Value("${auth.cookie.same-site:Lax}") String sameSite,
            @Value("${auth.jwt.access-token-expiration-minutes:60}") long accessTokenExpirationMinutes,
            @Value("${auth.refresh-token.expiration-days:7}") long refreshTokenExpirationDays) {

        boolean developmentMode = BundledKeyPolicy.developmentModeEnabled(environment);
        if (!developmentMode && Boolean.FALSE.equals(cookieSecureOverride)) {
            throw new IllegalStateException("AUTH_COOKIE_SECURE=false is only allowed with "
                    + BundledKeyPolicy.DEVELOPMENT_MODE_ENV + "=true: auth cookies must be Secure.");
        }
        this.secure = cookieSecureOverride != null ? cookieSecureOverride : !developmentMode;
        if (!ALLOWED_SAME_SITE.contains(sameSite)) {
            throw new IllegalStateException("AUTH_COOKIE_SAME_SITE must be one of " + ALLOWED_SAME_SITE
                    + " (got \"" + sameSite + "\").");
        }
        // Browsers reject SameSite=None without Secure, so login would silently fail.
        if ("None".equals(sameSite) && !secure) {
            throw new IllegalStateException("AUTH_COOKIE_SAME_SITE=None requires secure cookies "
                    + "(leave AUTH_COOKIE_SECURE unset or set it to true).");
        }
        this.sameSite = sameSite;
        this.accessTokenExpireSeconds = accessTokenExpirationMinutes * 60;
        this.refreshTokenExpireSeconds = refreshTokenExpirationDays * 24 * 60 * 60;
    }

    public void setAuthCookies(HttpServletResponse response, String accessToken, String refreshToken) {
        addCookie(response, ACCESS_COOKIE, accessToken, true, ACCESS_PATH, accessTokenExpireSeconds);
        addCookie(response, REFRESH_COOKIE, refreshToken, true, REFRESH_PATH, refreshTokenExpireSeconds);
        // Readable by JS on purpose: the SPA echoes it back in X-CSRF-Token. Lives as
        // long as the refresh token, so a silent refresh always has one to submit.
        addCookie(response, CSRF_COOKIE, generateCsrfToken(), false, "/", refreshTokenExpireSeconds);
    }

    public void clearAuthCookies(HttpServletResponse response) {
        addCookie(response, ACCESS_COOKIE, "", true, ACCESS_PATH, 0);
        addCookie(response, REFRESH_COOKIE, "", true, REFRESH_PATH, 0);
        addCookie(response, CSRF_COOKIE, "", false, "/", 0);
    }

    private void addCookie(HttpServletResponse response, String name, String value, boolean httpOnly,
                            String path, long maxAgeSeconds) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .httpOnly(httpOnly)
                .secure(secure)
                .sameSite(sameSite)
                .path(path)
                .maxAge(Duration.ofSeconds(maxAgeSeconds))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String generateCsrfToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
