package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.dto.ActivateCandidateRequest;
import com.handigital.talenthiring.authservice.dto.ProvisionCandidateRequest;
import com.handigital.talenthiring.authservice.dto.ProvisionCandidateResponse;
import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.AuthException;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.exception.ConflictException;
import com.handigital.talenthiring.authservice.exception.NotFoundException;
import com.handigital.talenthiring.authservice.exception.TenantMismatchException;
import com.handigital.talenthiring.authservice.repository.CandidateActivationTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Candidate login accounts: provisioning and one-time activation.
 *
 * Logging contract: never log a raw activation token, any part of it, a URL
 * containing it, or a password. Log user ID, tenant and outcome only.
 */
@Service
public class CandidateActivationService {

    private static final Logger log = LoggerFactory.getLogger(CandidateActivationService.class);
    static final String CANDIDATE_USER_TYPE = "CANDIDATE";
    static final String ACCOUNT_CONFLICT_MESSAGE =
            "An account with this email already exists and cannot be provisioned as a candidate account.";
    static final String IDENTITY_CONFLICT_MESSAGE =
            "This candidate or account is already linked to a different candidate identity.";
    static final String PENDING_CANDIDATE_NOT_FOUND_MESSAGE = "Pending candidate account not found.";

    private final UserRepository userRepository;
    private final CandidateActivationTokenRepository activationTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final ActivationTokenDeriver tokenDeriver;
    private final CandidateActivationNotifications activationNotifications;
    private final long tokenExpiryHours;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.handigital.talenthiring.authservice.client.audit.AuditClient auditClient;

    public CandidateActivationService(
            UserRepository userRepository,
            CandidateActivationTokenRepository activationTokenRepository,
            PasswordEncoder passwordEncoder,
            ActivationTokenDeriver tokenDeriver,
            CandidateActivationNotifications activationNotifications,
            @Value("${auth.candidate.activation-token-expiry-hours:48}") long tokenExpiryHours
    ) {
        this.userRepository = userRepository;
        this.activationTokenRepository = activationTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenDeriver = tokenDeriver;
        this.activationNotifications = activationNotifications;
        this.tokenExpiryHours = tokenExpiryHours;
    }

    /**
     * Idempotently provision a candidate user account and activation token.
     * Enforces ONE candidate login account per candidate email within the tenant.
     *
     * {@code trustedTenantId} is the authenticated caller's tenant (JWT claim).
     * The request's tenantId is kept only for backward compatibility and must
     * equal it. Every lookup is scoped to that tenant, and only an existing
     * CANDIDATE account is ever reused — a staff/admin account with the same
     * email, or a username already taken in another tenant, is refused without
     * being read back, modified or given an activation token.
     */
    @Transactional
    public ProvisionCandidateResponse provisionCandidate(ProvisionCandidateRequest request, String trustedTenantId) {
        if (trustedTenantId == null || trustedTenantId.isBlank()) {
            throw new AuthException("Authenticated caller has no tenant.");
        }
        if (request == null || request.email() == null || request.email().isBlank()) {
            throw new BadRequestException("Candidate email is required for provisioning");
        }
        if (request.candidateId() == null || request.candidateId() <= 0) {
            throw new BadRequestException("A valid candidateId is required for provisioning");
        }
        Integer candidateId = request.candidateId();

        String tenantId = trustedTenantId.trim();
        if (request.tenantId() != null && !request.tenantId().isBlank()
                && !tenantId.equals(request.tenantId().trim())) {
            log.warn("Candidate provisioning refused: request tenant does not match caller tenant={}", tenantId);
            throw new TenantMismatchException("The request tenantId does not match the authenticated tenant.");
        }

        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        String candidateName = (request.name() == null || request.name().isBlank()) ? normalizedEmail : request.name().trim();

        log.info("Candidate account provisioning requested in tenant={} for candidateId={}", tenantId, request.candidateId());

        // Concurrent provisionings of the same candidate (e.g. two applications
        // reaching the trigger together) run one after the other.
        userRepository.lockCandidateProvisioning(tenantId + "|" + normalizedEmail);

        Optional<User> existingUserOpt = findExistingCandidateAccount(tenantId, normalizedEmail);
        Optional<User> boundAccountOpt = userRepository.findByTenantIdAndCandidateId(tenantId, candidateId);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        if (existingUserOpt.isPresent()) {
            User existingUser = existingUserOpt.get();
            bindCandidateIdentity(existingUser, candidateId, boundAccountOpt, tenantId);

            // Case A: Candidate already has an active, verified account
            if (Boolean.TRUE.equals(existingUser.getVerified())) {
                log.info("Existing verified candidate account found (userId={}, tenant={})", existingUser.getId(), tenantId);
                return new ProvisionCandidateResponse("ALREADY_ACTIVE", existingUser.getId(), existingUser.getUsername(), false);
            }

            // Case B: Candidate account exists with pending activation (verified == false)
            Optional<CandidateActivationToken> activeTokenOpt = activationTokenRepository
                    .findFirstByUserIdAndTenantIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(
                            existingUser.getId(), tenantId, now);

            if (activeTokenOpt.isPresent()) {
                log.info("Pending candidate account already has an unexpired activation token (userId={}, tenant={})",
                        existingUser.getId(), tenantId);
                return new ProvisionCandidateResponse("PENDING_ACTIVATION", existingUser.getId(), existingUser.getUsername(), false);
            }

            // Existing token expired; issue a new one. The account itself is not changed.
            issueActivationToken(existingUser, tenantId, now);
            return new ProvisionCandidateResponse("ACTIVATION_TOKEN_CREATED", existingUser.getId(), existingUser.getUsername(), true);
        }

        // Case C: New candidate account creation. The candidate must not
        // already own an account (e.g. under a previous email).
        if (boundAccountOpt.isPresent()) {
            log.warn("Candidate provisioning refused in tenant={}: candidateId={} is already bound to userId={}",
                    tenantId, candidateId, boundAccountOpt.get().getId());
            throw new ConflictException(IDENTITY_CONFLICT_MESSAGE);
        }

        User newUser = new User();
        newUser.setCandidateId(candidateId);
        newUser.setTenantId(tenantId);
        newUser.setUsername(normalizedEmail);
        newUser.setEmail(normalizedEmail);
        newUser.setName(candidateName);
        newUser.setUserType(CANDIDATE_USER_TYPE);
        newUser.setActive(true);
        newUser.setVerified(false);
        newUser.setRegistrationCompleted("candidate");
        // Random unusable placeholder hash until the candidate sets their password via activation
        newUser.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));

        User savedUser;
        try {
            savedUser = userRepository.save(newUser);
        } catch (DataIntegrityViolationException exception) {
            // username is globally unique (the email is already a login in
            // another tenant), or a concurrent request bound this candidate
            // first. Refuse rather than look the other account up.
            log.warn("Candidate provisioning refused in tenant={}: username or candidate identity already in use", tenantId);
            throw new ConflictException(ACCOUNT_CONFLICT_MESSAGE);
        }
        log.info("Created candidate account (userId={}, tenant={})", savedUser.getId(), tenantId);

        issueActivationToken(savedUser, tenantId, now);
        return new ProvisionCandidateResponse("CREATED", savedUser.getId(), savedUser.getUsername(), true);
    }

    /**
     * The tenant's existing CANDIDATE account for this email, if any. Any other
     * account type sharing the email or username in the tenant is a conflict.
     */
    private Optional<User> findExistingCandidateAccount(String tenantId, String normalizedEmail) {
        Map<Integer, User> matches = new LinkedHashMap<>();
        for (User user : userRepository.findAllByTenantIdAndEmailIgnoreCase(tenantId, normalizedEmail)) {
            matches.put(user.getId(), user);
        }
        userRepository.findByUsernameAndTenantId(normalizedEmail, tenantId)
                .ifPresent(user -> matches.put(user.getId(), user));

        for (User user : matches.values()) {
            if (!isCandidateAccount(user, tenantId)) {
                log.warn("Candidate provisioning refused in tenant={}: email belongs to a non-candidate account (userId={})",
                        tenantId, user.getId());
                throw new ConflictException(ACCOUNT_CONFLICT_MESSAGE);
            }
        }
        if (matches.size() > 1) {
            log.warn("Candidate provisioning refused in tenant={}: {} candidate accounts share this email",
                    tenantId, matches.size());
            throw new ConflictException(ACCOUNT_CONFLICT_MESSAGE);
        }
        return matches.values().stream().findFirst();
    }

    /**
     * Binds {@code candidateId} to an existing CANDIDATE account of this tenant.
     * Already bound to it: no-op (idempotent). Unbound (accounts created before
     * V7): bound now — this explicit provisioning call is the only backfill
     * path; nothing is ever inferred from email alone. Bound to a different
     * candidate, or the candidate already owns another account: refused, and
     * the existing mapping is never rewritten.
     */
    private void bindCandidateIdentity(User account, Integer candidateId, Optional<User> boundAccount, String tenantId) {
        if (account.getCandidateId() != null && !account.getCandidateId().equals(candidateId)) {
            log.warn("Candidate provisioning refused in tenant={}: userId={} is bound to a different candidate",
                    tenantId, account.getId());
            throw new ConflictException(IDENTITY_CONFLICT_MESSAGE);
        }
        if (boundAccount.isPresent() && !boundAccount.get().getId().equals(account.getId())) {
            log.warn("Candidate provisioning refused in tenant={}: candidateId={} is already bound to userId={}",
                    tenantId, candidateId, boundAccount.get().getId());
            throw new ConflictException(IDENTITY_CONFLICT_MESSAGE);
        }
        if (account.getCandidateId() != null) {
            return;
        }
        account.setCandidateId(candidateId);
        try {
            userRepository.saveAndFlush(account);
        } catch (DataIntegrityViolationException exception) {
            log.warn("Candidate provisioning refused in tenant={}: candidateId={} was bound concurrently", tenantId, candidateId);
            throw new ConflictException(IDENTITY_CONFLICT_MESSAGE);
        }
        log.info("Bound candidateId={} to existing candidate account (userId={}, tenant={})",
                candidateId, account.getId(), tenantId);
    }

    private static boolean isCandidateAccount(User user, String tenantId) {
        return CANDIDATE_USER_TYPE.equalsIgnoreCase(user.getUserType()) && tenantId.equals(user.getTenantId());
    }

    /**
     * Issues the account's one current activation token and queues its
     * CANDIDATE_ACTIVATION notification in the same transaction. Any older
     * still-usable token is superseded first, so only the newest email's link
     * can resolve or activate. The raw token is derived from a random seed
     * (ActivationTokenDeriver), stored only as its SHA-256 hash, and never
     * logged; the notification carries only the token's opaque link reference.
     */
    private void issueActivationToken(User account, String tenantId, OffsetDateTime now) {
        int superseded = activationTokenRepository.revokeUsableTokens(account.getId(), tenantId, now);

        String seed = tokenDeriver.newSeed();
        String rawToken = tokenDeriver.rawToken(seed);

        CandidateActivationToken token = new CandidateActivationToken();
        token.setUserId(account.getId());
        token.setTenantId(tenantId);
        token.setTokenSeed(seed);
        token.setLinkRef(tokenDeriver.newLinkRef());
        token.setTokenHash(hashToken(rawToken));
        token.setExpiresAt(now.plusHours(tokenExpiryHours));
        token.setCreatedAt(now);
        CandidateActivationToken saved = activationTokenRepository.saveAndFlush(token);

        activationNotifications.enqueue(account, saved, rawToken, tokenExpiryHours);
        log.info("Candidate activation token issued (userId={}, tenant={}, expiresInHours={}, supersededTokens={})",
                account.getId(), tenantId, tokenExpiryHours, superseded);
    }

    /**
     * Invalidates every still-usable activation token of a pending CANDIDATE
     * account in the caller's tenant — e.g. after an activation link was exposed.
     *
     * Nothing else happens: no new token is issued, no notification is queued
     * and the account is not modified (it stays pending; a later provisioning
     * issues a fresh token the usual way). A revoked token is refused by
     * activation and by link resolution. Idempotent: 0 when nothing was usable.
     *
     * {@code trustedTenantId} is the authenticated caller's tenant (JWT claim).
     * An unknown user, another tenant's user, a non-candidate account and an
     * already-activated candidate all get the same not-found, and are never touched.
     */
    @Transactional
    public int revokePendingActivation(Integer userId, String trustedTenantId) {
        if (trustedTenantId == null || trustedTenantId.isBlank()) {
            throw new AuthException("Authenticated caller has no tenant.");
        }
        String tenantId = trustedTenantId.trim();

        Optional<User> account = userId == null ? Optional.empty() : userRepository.findByIdAndTenantId(userId, tenantId);
        if (account.isEmpty() || !isCandidateAccount(account.get(), tenantId)
                || Boolean.TRUE.equals(account.get().getVerified())) {
            log.warn("Candidate activation revocation refused in tenant={}: no pending candidate account with that id",
                    tenantId);
            throw new NotFoundException(PENDING_CANDIDATE_NOT_FOUND_MESSAGE);
        }

        int revoked = activationTokenRepository.revokeUsableTokens(userId, tenantId, OffsetDateTime.now(ZoneOffset.UTC));
        log.info("Candidate activation revoked (userId={}, tenant={}, revokedTokens={})", userId, tenantId, revoked);
        return revoked;
    }

    /**
     * Validates one-time activation token, sets candidate password, and marks account verified/active.
     */
    @Transactional
    public String activateCandidate(ActivateCandidateRequest request) {
        if (request == null || request.token() == null || request.token().isBlank()) {
            throw new BadRequestException("Activation token is required");
        }
        if (request.password() == null || request.password().length() < 8) {
            throw new BadRequestException("Password must be at least 8 characters long");
        }
        if (!request.password().equals(request.confirmPassword())) {
            throw new BadRequestException("Password and confirm password do not match");
        }

        String tokenHash = hashToken(request.token().trim());
        CandidateActivationToken token = activationTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new AuthException("Invalid activation token.", "TOKEN_INVALID"));

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        if (token.getUsedAt() != null) {
            log.warn("Attempt to reuse already-used activation token id={}", token.getId());
            throw new AuthException("Activation token has already been used.", "TOKEN_ALREADY_USED");
        }

        if (token.getRevokedAt() != null) {
            log.warn("Attempt to use superseded activation token id={}", token.getId());
            throw new AuthException("This activation link has been replaced by a newer one.", "TOKEN_SUPERSEDED");
        }

        if (token.getExpiresAt().isBefore(now)) {
            log.warn("Attempt to use expired activation token id={} (expired at {})", token.getId(), token.getExpiresAt());
            throw new AuthException("Activation token has expired.", "TOKEN_EXPIRED");
        }

        User user = userRepository.findById(token.getUserId())
                .orElseThrow(() -> new AuthException("Candidate user account not found.", "USER_NOT_FOUND"));

        // An activation token may only ever set the password of a CANDIDATE
        // account in the token's own tenant — never a staff/admin account.
        if (!isCandidateAccount(user, token.getTenantId())) {
            log.warn("Activation token id={} refused: bound account is not a candidate in tenant={} (userId={})",
                    token.getId(), token.getTenantId(), user.getId());
            throw new AuthException("Invalid activation token.", "TOKEN_INVALID");
        }

        user.setPassword(passwordEncoder.encode(request.password()));
        user.setVerified(true);
        user.setActive(true);
        userRepository.save(user);

        token.setUsedAt(now);
        activationTokenRepository.save(token);

        log.info("Candidate account activated (userId={}, tenant={})", user.getId(), token.getTenantId());
        if (auditClient != null) {
            auditClient.emit(com.handigital.talenthiring.authservice.client.audit.AuditEventPayload.builder()
                    .action("ACCOUNT_ACTIVATED")
                    .module("AUTH")
                    .entityType("user")
                    .entityId(String.valueOf(user.getId()))
                    .actorId(user.getId())
                    .actorName(user.getUsername() != null ? user.getUsername() : user.getName())
                    .actorRole(user.getUserType() != null ? user.getUserType() : "CANDIDATE")
                    .tenantId(token.getTenantId())
                    .detail("Candidate account activated")
                    .outcome("SUCCESS")
                    .build());
        }
        return "Account activated successfully. Please log in.";
    }

    public String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm is not available", exception);
        }
    }
}
