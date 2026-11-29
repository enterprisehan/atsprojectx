package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.repository.CandidateActivationTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * Turns an opaque activation link reference back into the candidate's real
 * activation URL — just in time, for Notification Service's delivery of that
 * one email (POST /internal/v1/candidate-activation-links/resolve).
 *
 * It never creates or changes a token. The link is handed out only while the
 * reference still names the account's current token: same tenant, unused,
 * not superseded, unexpired, a not-yet-activated CANDIDATE account, and a
 * re-derived token whose SHA-256 hash still equals the stored one (so a
 * rotated secret or tampered seed fails instead of producing another token).
 * Every refusal looks the same to the caller. Nothing about the token, seed,
 * hash or URL is ever logged.
 */
@Service
public class CandidateActivationLinkService {

    private static final Logger log = LoggerFactory.getLogger(CandidateActivationLinkService.class);

    /** The existing public activation route (frontend CandidateActivate page). */
    static final String ACTIVATION_PATH = "/candidate/activate";

    private final CandidateActivationTokenRepository tokenRepository;
    private final UserRepository userRepository;
    private final ActivationTokenDeriver tokenDeriver;
    private final CandidateActivationService activationService;
    private final String frontendBaseUrl;

    public CandidateActivationLinkService(CandidateActivationTokenRepository tokenRepository,
                                          UserRepository userRepository,
                                          ActivationTokenDeriver tokenDeriver,
                                          CandidateActivationService activationService,
                                          @Value("${auth.frontend-base-url:http://localhost:5173}") String frontendBaseUrl) {
        this.tokenRepository = tokenRepository;
        this.userRepository = userRepository;
        this.tokenDeriver = tokenDeriver;
        this.activationService = activationService;
        this.frontendBaseUrl = frontendBaseUrl.endsWith("/")
                ? frontendBaseUrl.substring(0, frontendBaseUrl.length() - 1)
                : frontendBaseUrl;
    }

    /** The activation URL for this tenant's reference, or empty when it must not be handed out. */
    @Transactional(readOnly = true)
    public Optional<String> resolve(String tenantId, String linkRef) {
        if (tenantId == null || tenantId.isBlank() || linkRef == null
                || !ActivationTokenDeriver.LINK_REF.matcher(linkRef).matches()) {
            return refuse(tenantId, "malformed request");
        }

        Optional<CandidateActivationToken> found = tokenRepository.findByTenantIdAndLinkRef(tenantId, linkRef);
        if (found.isEmpty()) {
            return refuse(tenantId, "unknown reference");
        }
        CandidateActivationToken token = found.get();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        if (token.getUsedAt() != null) {
            return refuse(tenantId, "token already used");
        }
        if (token.getRevokedAt() != null) {
            return refuse(tenantId, "token superseded");
        }
        if (!token.getExpiresAt().isAfter(now)) {
            return refuse(tenantId, "token expired");
        }
        if (token.getTokenSeed() == null) {
            return refuse(tenantId, "token is not linkable");
        }

        Optional<User> account = userRepository.findByIdAndTenantId(token.getUserId(), tenantId);
        if (account.isEmpty()
                || !CandidateActivationService.CANDIDATE_USER_TYPE.equals(account.get().getUserType())
                || Boolean.TRUE.equals(account.get().getVerified())) {
            return refuse(tenantId, "account is not a pending candidate");
        }

        String rawToken = tokenDeriver.rawToken(token.getTokenSeed());
        if (!constantTimeEquals(activationService.hashToken(rawToken), token.getTokenHash())) {
            return refuse(tenantId, "token does not match its seed");
        }

        log.info("Candidate activation link resolved for delivery (tokenId={}, userId={}, tenant={})",
                token.getId(), token.getUserId(), tenantId);
        return Optional.of(frontendBaseUrl + ACTIVATION_PATH + "?token=" + rawToken);
    }

    private static Optional<String> refuse(String tenantId, String reason) {
        log.warn("Candidate activation link not resolved (tenant={}): {}", tenantId, reason);
        return Optional.empty();
    }

    private static boolean constantTimeEquals(String a, String b) {
        return a != null && b != null && MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
