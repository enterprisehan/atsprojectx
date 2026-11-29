package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.config.BundledKeyPolicy;
import com.handigital.talenthiring.authservice.core.CookieService;
import com.handigital.talenthiring.authservice.dto.*;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.NotFoundException;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.AuthenticatedUser;
import com.handigital.talenthiring.authservice.security.StaffAccess;
import com.handigital.talenthiring.authservice.security.TrustedProxies;
import com.handigital.talenthiring.authservice.service.AuthService;
import com.handigital.talenthiring.authservice.service.CandidateActivationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Auth endpoints — 1:1 with Python's {@code app/api/v1/auth.py} (see the plan's
 * endpoint inventory table). All at {@code /api/v1/auth} per ticket §23.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final UserRepository userRepository;
    private final CookieService cookieService;
    private final CandidateActivationService candidateActivationService;
    private final TrustedProxies trustedProxies;
    private final boolean productionMode;
    private final boolean oneTimeSignupEnabled;

    public AuthController(AuthService authService, UserRepository userRepository,
                          CookieService cookieService, CandidateActivationService candidateActivationService,
                          TrustedProxies trustedProxies, Environment environment,
                          @Value("${auth.one-time-signup.enabled:false}") boolean oneTimeSignupEnabled) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.cookieService = cookieService;
        this.candidateActivationService = candidateActivationService;
        this.trustedProxies = trustedProxies;
        this.productionMode = BundledKeyPolicy.isProduction(environment);
        this.oneTimeSignupEnabled = oneTimeSignupEnabled;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                                HttpServletRequest servletRequest,
                                                jakarta.servlet.http.HttpServletResponse response) {
        AuthService.LoginResult result = authService.login(
                request.getUsername(), request.getPassword(), clientIp(servletRequest), userAgent(servletRequest));
        cookieService.setAuthCookies(response, result.accessToken(), result.refreshToken());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/login/recruiter")
    public ResponseEntity<LoginResponse> loginRecruiter(@Valid @RequestBody LoginRequest request,
                                                          HttpServletRequest servletRequest,
                                                          jakarta.servlet.http.HttpServletResponse response) {
        AuthService.LoginResult result = authService.loginRecruiter(
                request.getUsername(), request.getPassword(), clientIp(servletRequest), userAgent(servletRequest));
        cookieService.setAuthCookies(response, result.accessToken(), result.refreshToken());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/login/management")
    public ResponseEntity<LoginResponse> loginManagement(@Valid @RequestBody LoginRequest request,
                                                           HttpServletRequest servletRequest,
                                                           jakarta.servlet.http.HttpServletResponse response) {
        AuthService.LoginResult result = authService.loginManagement(
                request.getUsername(), request.getPassword(), clientIp(servletRequest), userAgent(servletRequest));
        cookieService.setAuthCookies(response, result.accessToken(), result.refreshToken());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/refresh")
    public ResponseEntity<MessageResponse> refresh(
            @CookieValue(name = CookieService.REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletRequest servletRequest,
            jakarta.servlet.http.HttpServletResponse response) {
        AuthService.RefreshResult result = authService.refresh(
                refreshToken, clientIp(servletRequest), userAgent(servletRequest));
        cookieService.setAuthCookies(response, result.accessToken(), result.refreshToken());
        return ResponseEntity.ok(new MessageResponse("Session refreshed"));
    }

    @PostMapping("/signup")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<MessageResponse> signup(@Valid @RequestBody SignupRequest request,
                                                    @AuthenticationPrincipal AuthenticatedUser principal) {
        User actor = loadActor(principal);
        String message = authService.signup(actor, request.username(), request.name(), request.email(), request.userType());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    // Unauthenticated. As in Python: closed under a production profile unless
    // AUTH_ONE_TIME_SIGNUP_ENABLED=true is set for the initial bootstrap.
    @PostMapping("/signup-onetime")
    public ResponseEntity<MessageResponse> signupOneTime(@Valid @RequestBody SignupOneTimeRequest request) {
        String message = authService.signupOneTime(request.tenantId(), request.username(), request.password(),
                request.name(), request.email(), productionMode, oneTimeSignupEnabled);
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @GetMapping(value = "/verify/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> verify(@PathVariable String token) {
        return ResponseEntity.ok(authService.verifyAccount(token));
    }

    @PostMapping("/generate_otp")
    public ResponseEntity<MessageResponse> generateOtp(@Valid @RequestBody GenerateOtpRequest request) {
        String message = authService.generateOtp(request.username(), request.email());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @PostMapping("/reset_password")
    public ResponseEntity<MessageResponse> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        String message = authService.resetPassword(request.username(), request.otp(),
                request.newPassword(), request.confirmPassword());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @PostMapping("/change_password")
    public ResponseEntity<MessageResponse> changePassword(@Valid @RequestBody ChangePasswordRequest request,
                                                             @AuthenticationPrincipal AuthenticatedUser principal) {
        User actor = loadActor(principal);
        String message = authService.changePassword(actor, request.oldPassword(),
                request.newPassword(), request.confirmPassword());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @PostMapping("/logout")
    public ResponseEntity<MessageResponse> logout(
            @CookieValue(name = CookieService.REFRESH_COOKIE, required = false) String refreshToken,
            @AuthenticationPrincipal AuthenticatedUser principal,
            jakarta.servlet.http.HttpServletResponse response) {
        authService.logout(refreshToken, principal != null ? principal.userId() : null,
                principal != null ? principal.tenantId() : null);
        cookieService.clearAuthCookies(response);
        return ResponseEntity.ok(new MessageResponse("Logged out successfully"));
    }

    @PostMapping("/candidate/provision")
    @PreAuthorize(StaffAccess.CANDIDATE_PROVISION)
    public ResponseEntity<ProvisionCandidateResponse> provisionCandidate(
            @Valid @RequestBody ProvisionCandidateRequest request,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        // The caller's JWT tenant is the only trusted tenant; the body's
        // tenantId must match it (checked in the service).
        ProvisionCandidateResponse response = candidateActivationService.provisionCandidate(
                request, principal != null ? principal.tenantId() : null);
        return ResponseEntity.ok(response);
    }

    /**
     * Invalidates a pending candidate account's usable activation token(s) —
     * e.g. after a link was exposed — without activating the account, issuing a
     * new token or sending an email. Tenant comes only from the caller's JWT;
     * unknown, other-tenant, non-candidate and already-activated accounts all get
     * the same 404. Idempotent; the response holds only the number revoked.
     */
    @PostMapping("/candidate/{userId}/activation/revoke")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<Map<String, Integer>> revokeCandidateActivation(
            @PathVariable Integer userId,
            @AuthenticationPrincipal AuthenticatedUser principal) {
        int revoked = candidateActivationService.revokePendingActivation(
                userId, principal != null ? principal.tenantId() : null);
        return ResponseEntity.ok(Map.of("revoked", revoked));
    }

    @PostMapping("/candidate/activate")
    public ResponseEntity<MessageResponse> activateCandidate(
            @Valid @RequestBody ActivateCandidateRequest request) {
        String message = candidateActivationService.activateCandidate(request);
        return ResponseEntity.ok(new MessageResponse(message));
    }

    private User loadActor(AuthenticatedUser principal) {
        return userRepository.findById(principal.userId())
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    // The session's recorded IP: forwarded headers count only from a trusted proxy.
    private String clientIp(HttpServletRequest request) {
        return trustedProxies.resolveClientIp(request);
    }

    private String userAgent(HttpServletRequest request) {
        return request.getHeader("User-Agent");
    }
}
