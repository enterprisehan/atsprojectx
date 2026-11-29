package com.handigital.talenthiring.authservice.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Stage A1: auth cookies are Secure unless the deployment explicitly enables
 * development mode (AUTH_INSECURE_DEVELOPMENT_MODE=true); profile names no longer
 * decide it, so a custom production profile cannot ship insecure cookies.
 * AUTH_COOKIE_SECURE=false is refused outside development mode. HttpOnly,
 * SameSite, paths and lifetimes stay as before.
 */
class CookieServiceSecurityTest {

    private static MockEnvironment profiles(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    private static MockEnvironment developmentMode(String... profiles) {
        return profiles(profiles).withProperty("auth.insecure-development-mode", "true");
    }

    private static CookieService cookies(Boolean secureOverride, Environment environment, String sameSite) {
        return new CookieService(secureOverride, environment, sameSite, 60, 7);
    }

    private static List<String> setCookies(CookieService service) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        service.setAuthCookies(response, "access-token", "refresh-token");
        return response.getHeaders("Set-Cookie");
    }

    private static String cookie(List<String> headers, String name) {
        return headers.stream().filter(h -> h.startsWith(name + "=")).findFirst().orElseThrow();
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void productionProfileMakesEveryAuthCookieSecure(String production) {
        List<String> headers = setCookies(cookies(null, profiles(production), "Lax"));

        assertThat(headers).hasSize(3).allMatch(h -> h.contains("; Secure"));
    }

    @Test
    void productionActivatedThroughSpringProfilesActiveMakesCookiesSecure() {
        MockEnvironment environment = new MockEnvironment().withProperty("spring.profiles.active", "eu, production");

        assertThat(setCookies(cookies(null, environment, "Lax"))).allMatch(h -> h.contains("; Secure"));
    }

    @Test
    void productionFromAProfileGroupMakesCookiesSecureInARealStartup() {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(CookieService.class)
                .web(WebApplicationType.NONE)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .run("--spring.profiles.active=eu-live", "--spring.profiles.group.eu-live=prod")) {
            assertThat(setCookies(context.getBean(CookieService.class))).allMatch(h -> h.contains("; Secure"));
        }
    }

    /** Unknown, custom or look-alike profile names (or none) are Secure: nothing is inferred from a name. */
    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "staging", "k8s", "eu-live", "preprod", "nonprod", "default"})
    void anyProfileWithoutDevelopmentModeGetsSecureCookies(String profile) {
        assertThat(setCookies(cookies(null, profiles(profile), "Lax"))).hasSize(3).allMatch(h -> h.contains("; Secure"));
        assertThat(setCookies(cookies(null, new MockEnvironment(), "Lax"))).allMatch(h -> h.contains("; Secure"));
        assertThat(setCookies(cookies(null, null, "Lax"))).allMatch(h -> h.contains("; Secure"));
    }

    @Test
    void explicitDevelopmentModeKeepsCookiesInsecureForPlainHttpDevelopment() {
        assertThat(setCookies(cookies(null, developmentMode("dev"), "Lax"))).noneMatch(h -> h.contains("Secure"));
        assertThat(setCookies(cookies(false, developmentMode(), "Lax"))).noneMatch(h -> h.contains("Secure"));
    }

    @Test
    void developmentModeCannotBeCombinedWithAProductionProfile() {
        assertThatThrownBy(() -> cookies(null, developmentMode("prod"), "Lax"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot be combined with a production profile");
    }

    @Test
    void explicitOverrideTurnsSecureOnOutsideProduction() {
        assertThat(setCookies(cookies(true, profiles("dev"), "Lax"))).allMatch(h -> h.contains("; Secure"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "staging", "k8s", "eu-live"})
    void anExplicitlyInsecureConfigurationIsRefusedOutsideDevelopmentMode(String profile) {
        assertThatThrownBy(() -> cookies(false, profiles(profile), "Lax"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AUTH_COOKIE_SECURE=false is only allowed with AUTH_INSECURE_DEVELOPMENT_MODE=true");
        assertThat(setCookies(cookies(true, profiles(profile), "Lax"))).allMatch(h -> h.contains("; Secure"));
    }

    @Test
    void sameSiteNoneRequiresSecureCookies() {
        assertThatThrownBy(() -> cookies(null, developmentMode("dev"), "None"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("requires secure cookies");
        assertThat(setCookies(cookies(null, profiles("prod"), "None"))).allMatch(h -> h.contains("SameSite=None"));
        assertThat(setCookies(cookies(null, profiles("staging"), "None"))).allMatch(h -> h.contains("SameSite=None") && h.contains("; Secure"));
    }

    @Test
    void unknownSameSiteValueIsRejected() {
        assertThatThrownBy(() -> cookies(null, profiles("dev"), "lax-ish"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AUTH_COOKIE_SAME_SITE must be one of");
    }

    @Test
    void attributesOtherThanSecureAreUnchanged() {
        List<String> headers = setCookies(cookies(null, profiles("prod"), "Lax"));

        assertThat(cookie(headers, CookieService.ACCESS_COOKIE))
                .contains("Path=/api", "Max-Age=3600", "HttpOnly", "SameSite=Lax");
        assertThat(cookie(headers, CookieService.REFRESH_COOKIE))
                .contains("Path=/api/v1/auth/refresh", "Max-Age=604800", "HttpOnly", "SameSite=Lax");
        assertThat(cookie(headers, CookieService.CSRF_COOKIE))
                .contains("Path=/", "Max-Age=604800", "SameSite=Lax")
                .doesNotContain("HttpOnly");
    }

    @Test
    void clearingCookiesKeepsTheSameSecurityAttributes() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        cookies(null, profiles("prod"), "Lax").clearAuthCookies(response);

        assertThat(response.getHeaders("Set-Cookie")).hasSize(3)
                .allMatch(h -> h.contains("Max-Age=0") && h.contains("; Secure"));
    }
}
