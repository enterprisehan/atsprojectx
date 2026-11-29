package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.dto.SignupOneTimeRequest;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.TrustedProxies;
import com.handigital.talenthiring.authservice.service.AuthService;
import com.handigital.talenthiring.authservice.service.CandidateActivationService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * The controller passes the real production mode and the
 * {@code auth.one-time-signup.enabled} flag to the service; it used to pass the
 * constants (false, true), so the production gate could never close.
 */
class OneTimeSignupWiringTest {

    private static final SignupOneTimeRequest REQUEST =
            new SignupOneTimeRequest("acme", "admin", "Bootstrap1!", "Admin", "admin@example.com");

    private final AuthService authService = mock(AuthService.class);

    private AuthController controller(MockEnvironment environment, boolean enabled) {
        return new AuthController(authService, mock(UserRepository.class), mock(CookieService.class),
                mock(CandidateActivationService.class), new TrustedProxies("127.0.0.1"), environment, enabled);
    }

    private void verifyFlags(boolean productionMode, boolean enabled) {
        verify(authService).signupOneTime(anyString(), anyString(), anyString(), anyString(), anyString(),
                eq(productionMode), eq(enabled));
    }

    @Test
    void productionProfile_isPassedAsProductionMode() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        controller(environment, false).signupOneTime(REQUEST);

        verifyFlags(true, false);
    }

    @Test
    void explicitFlag_isPassedThrough() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("production");

        controller(environment, true).signupOneTime(REQUEST);

        verifyFlags(true, true);
    }

    @Test
    void developmentProfile_isNotProduction() {
        controller(new MockEnvironment(), false).signupOneTime(REQUEST);

        verifyFlags(false, false);
    }
}
