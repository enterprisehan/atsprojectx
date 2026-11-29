package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.ConflictException;
import com.handigital.talenthiring.authservice.exception.PermissionDeniedException;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.security.RefreshTokenService;
import com.handigital.talenthiring.authservice.security.SecurityEventLogger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The gates of the unauthenticated {@code /signup-onetime} bootstrap: closed in
 * production unless explicitly enabled (Python parity), and never for a tenant
 * that already has accounts.
 */
@ExtendWith(MockitoExtension.class)
class OneTimeSignupGateTest {

    private static final String TENANT = "acme";

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private JwtService jwtService;
    @Mock private RefreshTokenService refreshTokenService;
    @Mock private EmailService emailService;
    @Mock private PermissionService permissionService;
    @Mock private SecurityEventLogger securityEventLogger;
    @Mock private OtpAttemptTracker otpAttemptTracker;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, passwordEncoder, jwtService, refreshTokenService,
                emailService, permissionService, securityEventLogger, otpAttemptTracker, "http://localhost:8080");
        lenient().when(passwordEncoder.encode(anyString())).thenReturn("$2a$encoded");
        lenient().when(jwtService.generateVerificationToken(anyInt())).thenReturn("verification-token");
        lenient().when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(42);
            return user;
        });
    }

    private String bootstrap(boolean productionMode, boolean enabled) {
        return authService.signupOneTime(TENANT, "admin", "Bootstrap1!", "Admin", "admin@example.com",
                productionMode, enabled);
    }

    @Test
    void production_whenNotEnabled_isRefusedBeforeAnyLookup() {
        assertThrows(PermissionDeniedException.class, () -> bootstrap(true, false));
        verify(userRepository, never()).save(any());
        verify(userRepository, never()).existsByTenantId(anyString());
    }

    @Test
    void production_whenExplicitlyEnabled_bootstrapsAnEmptyTenant() {
        when(userRepository.findFirstByRegistrationCompleted("one_time:" + TENANT)).thenReturn(Optional.empty());
        when(userRepository.existsByTenantId(TENANT)).thenReturn(false);

        bootstrap(true, true);

        verify(userRepository).save(any(User.class));
    }

    @Test
    void development_bootstrapsAnEmptyTenantWithoutTheFlag() {
        when(userRepository.findFirstByRegistrationCompleted("one_time:" + TENANT)).thenReturn(Optional.empty());
        when(userRepository.existsByTenantId(TENANT)).thenReturn(false);

        bootstrap(false, false);

        verify(userRepository).save(any(User.class));
    }

    @Test
    void tenantWithExistingAccountsButNoMarker_isRefused() {
        when(userRepository.findFirstByRegistrationCompleted("one_time:" + TENANT)).thenReturn(Optional.empty());
        when(userRepository.existsByTenantId(TENANT)).thenReturn(true);

        assertThrows(ConflictException.class, () -> bootstrap(false, true));
        verify(userRepository, never()).save(any());
    }
}
