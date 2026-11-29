package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.dto.LoginResponse;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.AuthException;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.exception.ConflictException;
import com.handigital.talenthiring.authservice.exception.NotFoundException;
import com.handigital.talenthiring.authservice.exception.PermissionDeniedException;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.JwtService;
import com.handigital.talenthiring.authservice.security.RefreshTokenService;
import com.handigital.talenthiring.authservice.security.SecurityEventLogger;
import io.jsonwebtoken.Claims;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * Authentication & account business logic.
 *
 * Access-token permissions are resolved centrally by PermissionService and
 * embedded into the signed access JWT. Downstream services can therefore
 * perform local authorization without direct access to Auth Service data.
 */
@Service
public class AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String OTP_ALPHABET = "0123456789";

    private static final int OTP_EXPIRY_SECONDS = 600;

    private static final int OTP_MAX_ATTEMPTS = 3;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final EmailService emailService;
    private final PermissionService permissionService;
    private final SecurityEventLogger securityEventLogger;
    private final OtpAttemptTracker otpAttemptTracker;
    private final String frontendBaseUrl;

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RefreshTokenService refreshTokenService,
            EmailService emailService,
            PermissionService permissionService,
            SecurityEventLogger securityEventLogger,
            OtpAttemptTracker otpAttemptTracker,
            @Value("${auth.frontend-base-url:http://localhost:5173}")
            String frontendBaseUrl) {

        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.emailService = emailService;
        this.permissionService = permissionService;
        this.securityEventLogger = securityEventLogger;
        this.otpAttemptTracker = otpAttemptTracker;
        this.frontendBaseUrl = frontendBaseUrl;
    }

    // ------------------------------------------------------------------ login

    private User authenticate(
            String username,
            String password,
            String userType,
            String ipAddress) {

        User user = (userType == null
                ? userRepository.findByUsername(username).or(() -> userRepository.findByEmail(username))
                : userRepository.findByUsernameAndUserType(username, userType))
                .orElse(null);

        if (user == null
                || !passwordEncoder.matches(password, user.getPassword())) {

            securityEventLogger.loginFailed(
                    username,
                    "invalid_credentials",
                    ipAddress
            );

            throw new AuthException("Invalid username or password");
        }

        if (!Boolean.TRUE.equals(user.getActive())) {

            securityEventLogger.loginFailed(
                    username,
                    "inactive_account",
                    ipAddress
            );

            throw new AuthException(
                    "Your account is not active. Please contact the administrator."
            );
        }

        if (!Boolean.TRUE.equals(user.getVerified())) {

            securityEventLogger.loginFailed(
                    username,
                    "unverified_account",
                    ipAddress
            );

            throw new AuthException(
                    "Your account is not verified yet. Please check your email for the verification link."
            );
        }

        return user;
    }

    @Transactional
    public LoginResult login(
            String username,
            String password,
            String ipAddress,
            String userAgent) {

        User user = authenticate(
                username,
                password,
                null,
                ipAddress
        );

        return issueTokens(
                user,
                ipAddress,
                userAgent
        );
    }

    @Transactional
    public LoginResult loginRecruiter(
            String username,
            String password,
            String ipAddress,
            String userAgent) {

        User user = authenticate(
                username,
                password,
                "RECRUITER",
                ipAddress
        );

        return issueTokens(
                user,
                ipAddress,
                userAgent
        );
    }

    @Transactional
    public LoginResult loginManagement(
            String username,
            String password,
            String ipAddress,
            String userAgent) {

        User user = authenticate(
                username,
                password,
                "MANAGEMENT",
                ipAddress
        );

        return issueTokens(
                user,
                ipAddress,
                userAgent
        );
    }

    /**
     * Issue access + refresh tokens.
     *
     * Permissions are resolved from the tenant and user's role at the moment
     * the access token is issued.
     */
    private LoginResult issueTokens(
            User user,
            String ipAddress,
            String userAgent) {

        Set<String> permissions =
                permissionService.permissionsFor(
                        user.getTenantId(),
                        user.getUserType()
                );

        String access = jwtService.generateAccessToken(
                user.getId(),
                user.getUsername(),
                user.getUserType(),
                user.getTenantId(),
                permissions,
                user.getCandidateId(),
                user.getEmail()
        );

        RefreshTokenService.GeneratedRefreshToken refresh =
                refreshTokenService.createRefreshToken(
                        user.getId(),
                        ipAddress,
                        userAgent
                );

        securityEventLogger.loginSucceeded(
                user.getId(),
                user.getUsername(),
                user.getTenantId(),
                ipAddress
        );

        LoginResponse response = new LoginResponse(
                user.getId(),
                user.getUsername(),
                user.getName(),
                user.getEmail()
        );

        return new LoginResult(
                response,
                access,
                refresh.rawToken()
        );
    }

    // ---------------------------------------------------------------- refresh

    @Transactional
    public RefreshResult refresh(
            String rawRefreshToken,
            String ipAddress,
            String userAgent) {

        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new AuthException("Not authenticated.");
        }

        RefreshTokenService.GeneratedRefreshToken rotated =
                refreshTokenService.rotateRefreshToken(
                        rawRefreshToken,
                        ipAddress,
                        userAgent
                );

        User user = userRepository.findById(
                        rotated.entity().getUserId()
                )
                .orElseThrow(
                        () -> new AuthException("User no longer exists.")
                );

        if (!Boolean.TRUE.equals(user.getActive())) {
            throw new AuthException(
                    "Your account is not active."
            );
        }

        /*
         * Resolve permissions again during refresh.
         *
         * This means changes to the user's role/permissions are reflected
         * when the next access token is issued.
         */
        Set<String> permissions =
                permissionService.permissionsFor(
                        user.getTenantId(),
                        user.getUserType()
                );

        String access = jwtService.generateAccessToken(
                user.getId(),
                user.getUsername(),
                user.getUserType(),
                user.getTenantId(),
                permissions,
                user.getCandidateId(),
                user.getEmail()
        );

        return new RefreshResult(
                access,
                rotated.rawToken()
        );
    }

    // ----------------------------------------------------------------- logout

    @Transactional
    public void logout(
            String rawRefreshToken,
            Integer userId,
            String tenantId) {

        refreshTokenService.revokeByRawToken(rawRefreshToken);

        if (userId != null) {
            securityEventLogger.logout(
                    userId,
                    tenantId
            );
        }
    }

    // ----------------------------------------------------------------- signup

    /**
     * Admin-initiated invite-by-email account creation.
     */
    @Transactional
    public String signup(
            User actor,
            String username,
            String name,
            String email,
            String userType) {

        validateAssignableRole(
                actor.getTenantId(),
                userType
        );

        if (userRepository
                .findFirstByUsernameOrEmailOrName(
                        username,
                        email,
                        name
                )
                .isPresent()) {

            throw new ConflictException(
                    "Account with the same Username, Email, or Name already exists."
            );
        }

        String plainPassword = generateRandomPassword();

        User newUser = new User();

        newUser.setTenantId(actor.getTenantId());
        newUser.setUsername(username);
        newUser.setPassword(
                passwordEncoder.encode(plainPassword)
        );
        newUser.setName(name);
        newUser.setEmail(email);
        newUser.setUserType(userType);
        newUser.setCreatedBy(actor.getUsername());
        newUser.setActive(true);
        newUser.setVerified(false);
        newUser.setOtpAttempts(0);
        newUser.setImageDeleted(false);

        newUser = userRepository.save(newUser);

        String link = verificationLink(newUser.getId());

        emailService.sendAccountVerification(
                newUser.getEmail(),
                newUser.getName(),
                newUser.getUsername(),
                plainPassword,
                link
        );

        return "A verification email has been sent to your email address. Please check your inbox.";
    }

    /**
     * Admin sets the password directly; the account is immediately active
     * and verified.
     */
    @Transactional
    public User createStaff(
            User actor,
            String username,
            String name,
            String email,
            String userType,
            String password,
            String department) {

        validateAssignableRole(
                actor.getTenantId(),
                userType
        );

        if (userRepository
                .findFirstByUsernameOrEmailOrName(
                        username,
                        email,
                        name
                )
                .isPresent()) {

            throw new ConflictException(
                    "Account with the same Username, Email, or Name already exists."
            );
        }

        User newUser = new User();

        newUser.setTenantId(actor.getTenantId());
        newUser.setUsername(username);
        newUser.setPassword(
                passwordEncoder.encode(password)
        );
        newUser.setName(name);
        newUser.setEmail(email);
        newUser.setUserType(userType);
        newUser.setCreatedBy(actor.getUsername());
        newUser.setActive(true);
        newUser.setVerified(true);
        newUser.setOtpAttempts(0);
        newUser.setImageDeleted(false);
        newUser.setRegistrationCompleted("staff");
        newUser.setDepartment(blankToNull(department));

        return userRepository.save(newUser);
    }

    /**
     * One-time bootstrap of the first management account.
     */
    @Transactional
    public String signupOneTime(
            String tenantId,
            String username,
            String password,
            String name,
            String email,
            boolean productionMode,
            boolean enableOneTimeSignup) {

        if (productionMode && !enableOneTimeSignup) {
            throw new PermissionDeniedException(
                    "One-time registration is disabled in production. Enable it only for the initial bootstrap."
            );
        }

        // Only a tenant's first account: an existing tenant (also one whose
        // users were imported without the one_time marker) is never re-bootstrapped.
        if (userRepository
                .findFirstByRegistrationCompleted(
                        "one_time:" + tenantId
                )
                .isPresent()
                || userRepository.existsByTenantId(tenantId)) {

            throw new ConflictException(
                    "The one-time registration for this tenant has already been completed."
            );
        }

        User newUser = new User();

        newUser.setTenantId(tenantId);
        newUser.setUsername(username);
        newUser.setPassword(
                passwordEncoder.encode(password)
        );
        newUser.setName(name);
        newUser.setEmail(email);
        newUser.setUserType("MANAGEMENT");
        newUser.setActive(true);
        newUser.setVerified(false);
        newUser.setOtpAttempts(0);
        newUser.setImageDeleted(false);
        newUser.setRegistrationCompleted(
                "one_time:" + tenantId
        );

        newUser = userRepository.save(newUser);

        String link = verificationLink(newUser.getId());

        emailService.sendAccountVerification(
                newUser.getEmail(),
                newUser.getName(),
                newUser.getUsername(),
                password,
                link
        );

        return "A verification email has been sent to your email address. Please check your inbox.";
    }

    private void validateAssignableRole(
            String tenantId,
            String userType) {

        if (userType == null
                || "candidate".equals(userType)
                || !permissionService.roleExists(
                tenantId,
                userType
        )) {

            throw new BadRequestException(
                    "Invalid role"
            );
        }
    }

    // ----------------------------------------------------------------- verify

    public String verifyAccount(String token) {

        Integer userId;

        try {
            Claims claims =
                    jwtService.validateToken(
                            token,
                            "email_verify"
                    );

            userId = Integer.valueOf(
                    claims.getSubject()
            );

        } catch (Exception e) {
            return expiredVerificationPage();
        }

        User user =
                userRepository.findById(userId)
                        .orElse(null);

        if (user == null) {
            return expiredVerificationPage();
        }

        boolean already =
                Boolean.TRUE.equals(
                        user.getVerified()
                );

        if (!already) {
            user.setVerified(true);
            userRepository.save(user);
        }

        String verb =
                already
                        ? "is already"
                        : "has been Successfully";

        String loginPath =
                "MANAGEMENT".equals(user.getUserType())
                        ? "/ManagementLogin"
                        : "/RecruitmentLogin";

        String kind =
                "MANAGEMENT".equals(user.getUserType())
                        ? "Management"
                        : "Recruiter";

        return simpleMessagePage(
                "Your " + kind + " Account "
                        + verb
                        + " Verified. Please Login!",
                frontendBaseUrl + loginPath
        );
    }

    private String expiredVerificationPage() {

        return simpleMessagePage(
                "Your verification link has expired. Please contact management to activate your account.",
                null
        );
    }

    private String simpleMessagePage(
            String message,
            String redirectUrl) {

        String meta =
                redirectUrl != null
                        ? "<meta http-equiv=\"refresh\" content=\"3;url="
                        + redirectUrl
                        + "\">"
                        : "";

        return "<!doctype html><html><head>"
                + meta
                + "<title>Talent Hiring</title></head><body><p>"
                + message
                + "</p></body></html>";
    }

    private String verificationLink(Integer userId) {

        String token =
                jwtService.generateVerificationToken(userId);

        return frontendBaseUrl
                + "/api/v1/auth/verify/"
                + token;
    }

    // -------------------------------------------------------------------- otp

    @Transactional
    public String generateOtp(
            String username,
            String email) {

        User user =
                userRepository
                        .findByUsernameAndEmail(
                                username,
                                email
                        )
                        .orElseThrow(
                                () -> new NotFoundException(
                                        "User does not exist."
                                )
                        );

        String otp = generateSixDigitOtp();

        user.setOtp(otp);
        user.setOtpCreatedAt(
                OffsetDateTime.now(ZoneOffset.UTC)
        );
        user.setOtpAttempts(0);

        userRepository.save(user);

        emailService.sendOtp(
                email,
                user.getName(),
                otp
        );

        return "OTP has been sent to your email.";
    }

    @Transactional
    public String resetPassword(
            String username,
            String otp,
            String newPassword,
            String confirmPassword) {

        if (!newPassword.equals(confirmPassword)) {
            throw new BadRequestException(
                    "Invalid OTP or password confirmation. Please try again."
            );
        }

        User user =
                userRepository
                        .findByUsername(username)
                        .orElse(null);

        if (user == null || user.getOtp() == null) {
            throw new BadRequestException(
                    "Invalid OTP or password confirmation. Please try again."
            );
        }

        if (user.getOtpCreatedAt() != null) {

            long ageSeconds =
                    java.time.Duration.between(
                            user.getOtpCreatedAt(),
                            OffsetDateTime.now(ZoneOffset.UTC)
                    ).getSeconds();

            if (ageSeconds > OTP_EXPIRY_SECONDS) {

                otpAttemptTracker.clearOtp(
                        user.getId()
                );

                throw new BadRequestException(
                        "OTP has expired. Please request a new one."
                );
            }
        }

        int attempts =
                user.getOtpAttempts() == null
                        ? 0
                        : user.getOtpAttempts();

        if (attempts >= OTP_MAX_ATTEMPTS) {

            otpAttemptTracker.clearOtp(
                    user.getId()
            );

            throw new BadRequestException(
                    "Too many incorrect attempts. Please request a new OTP."
            );
        }

        if (!constantTimeEquals(
                user.getOtp(),
                otp)) {

            otpAttemptTracker.recordFailedAttempt(
                    user.getId(),
                    attempts + 1
            );

            throw new BadRequestException(
                    "Invalid OTP or password confirmation. Please try again."
            );
        }

        if (passwordEncoder.matches(
                newPassword,
                user.getPassword())) {

            throw new BadRequestException(
                    "New password is the same as the old password"
            );
        }

        user.setPassword(
                passwordEncoder.encode(newPassword)
        );

        clearOtp(user);

        userRepository.save(user);

        refreshTokenService.revokeAllForUser(
                user.getId()
        );

        securityEventLogger.passwordReset(
                user.getId(),
                user.getTenantId()
        );

        securityEventLogger.otpVerified(
                user.getId(),
                user.getTenantId()
        );

        emailService.sendPasswordChanged(
                user.getEmail(),
                user.getName(),
                user.getUsername()
        );

        return "Password changed successfully.";
    }

    private void clearOtp(User user) {

        user.setOtp(null);
        user.setOtpCreatedAt(null);
        user.setOtpAttempts(0);
    }

    // ------------------------------------------------------------ change pw

    @Transactional
    public String changePassword(
            User user,
            String oldPassword,
            String newPassword,
            String confirmPassword) {

        if (!passwordEncoder.matches(
                oldPassword,
                user.getPassword())) {

            throw new BadRequestException(
                    "Invalid old password."
            );
        }

        if (oldPassword.equals(newPassword)) {

            throw new BadRequestException(
                    "New password cannot be the same as the old password."
            );
        }

        if (!newPassword.equals(confirmPassword)) {

            throw new BadRequestException(
                    "New password and confirm password is not matching."
            );
        }

        user.setPassword(
                passwordEncoder.encode(newPassword)
        );

        userRepository.save(user);

        refreshTokenService.revokeAllForUser(
                user.getId()
        );

        securityEventLogger.passwordChanged(
                user.getId(),
                user.getTenantId()
        );

        emailService.sendPasswordChanged(
                user.getEmail(),
                user.getName(),
                user.getUsername()
        );

        if ("MANAGEMENT".equals(user.getUserType())) {
            return "Password changed successfully for management "
                    + user.getUsername()
                    + ".";
        }

        if ("RECRUITER".equals(user.getUserType())) {
            return "Password changed successfully for recruiter "
                    + user.getUsername()
                    + ".";
        }

        return "Password changed successfully.";
    }

    // ------------------------------------------------------------------ util

    private boolean constantTimeEquals(
            String a,
            String b) {

        return java.security.MessageDigest.isEqual(
                a.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8
                ),
                b.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8
                )
        );
    }

    private String generateSixDigitOtp() {

        StringBuilder sb =
                new StringBuilder(6);

        for (int i = 0; i < 6; i++) {
            sb.append(
                    OTP_ALPHABET.charAt(
                            RANDOM.nextInt(
                                    OTP_ALPHABET.length()
                            )
                    )
            );
        }

        return sb.toString();
    }

    private String generateRandomPassword() {

        String upper =
                "ABCDEFGHIJKLMNOPQRSTUVWXYZ";

        String lower =
                "abcdefghijklmnopqrstuvwxyz";

        String digits =
                "0123456789";

        String special =
                "!@#$%^&*";

        String all =
                upper + lower + digits + special;

        List<Character> chars =
                new java.util.ArrayList<>(
                        List.of(
                                upper.charAt(
                                        RANDOM.nextInt(
                                                upper.length()
                                        )
                                ),
                                lower.charAt(
                                        RANDOM.nextInt(
                                                lower.length()
                                        )
                                ),
                                digits.charAt(
                                        RANDOM.nextInt(
                                                digits.length()
                                        )
                                ),
                                special.charAt(
                                        RANDOM.nextInt(
                                                special.length()
                                        )
                                )
                        )
                );

        for (int i = 0; i < 8; i++) {

            chars.add(
                    all.charAt(
                            RANDOM.nextInt(
                                    all.length()
                            )
                    )
            );
        }

        java.util.Collections.shuffle(
                chars,
                RANDOM
        );

        StringBuilder sb =
                new StringBuilder();

        chars.forEach(sb::append);

        return sb.toString();
    }

    private String blankToNull(String value) {

        if (value == null) {
            return null;
        }

        String trimmed = value.strip();

        return trimmed.isEmpty()
                ? null
                : trimmed;
    }

    public record LoginResult(
            LoginResponse response,
            String accessToken,
            String refreshToken) {
    }

    public record RefreshResult(
            String accessToken,
            String refreshToken) {
    }
}