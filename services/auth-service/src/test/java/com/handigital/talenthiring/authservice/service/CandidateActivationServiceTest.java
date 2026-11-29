package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.dto.ActivateCandidateRequest;
import com.handigital.talenthiring.authservice.dto.ProvisionCandidateRequest;
import com.handigital.talenthiring.authservice.dto.ProvisionCandidateResponse;
import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.AuthException;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.exception.ConflictException;
import com.handigital.talenthiring.authservice.exception.TenantMismatchException;
import com.handigital.talenthiring.authservice.repository.CandidateActivationTokenRepository;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CandidateActivationServiceTest {

    private static final String TENANT = "tenant-activation-test";

    @Mock
    private UserRepository userRepository;

    @Mock
    private CandidateActivationTokenRepository tokenRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private CandidateActivationNotifications activationNotifications;

    static final String TEST_LINK_SECRET = "unit-test-candidate-activation-link-secret-32b+";
    private final ActivationTokenDeriver tokenDeriver = new ActivationTokenDeriver(TEST_LINK_SECRET);

    private CandidateActivationService candidateActivationService;

    @BeforeEach
    void setUp() {
        candidateActivationService = new CandidateActivationService(
                userRepository,
                tokenRepository,
                passwordEncoder,
                tokenDeriver,
                activationNotifications,
                48
        );
        // Issuing a token persists it with saveAndFlush; echo it back with an id, as JPA would.
        lenient().when(tokenRepository.saveAndFlush(any(CandidateActivationToken.class))).thenAnswer(invocation -> {
            CandidateActivationToken saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(java.util.UUID.randomUUID());
            }
            return saved;
        });
    }

    @Test
    void provisionCandidate_createsNewUserAndToken() {
        ProvisionCandidateRequest request = new ProvisionCandidateRequest(
                101,
                "rahul.test@example.com",
                "Rahul Sharma",
                TENANT
        );

        when(passwordEncoder.encode(any())).thenReturn("bcrypt-temp-hash");

        User savedUser = new User();
        savedUser.setId(42);
        savedUser.setName("Rahul Sharma");
        savedUser.setUsername("rahul.test@example.com");
        savedUser.setEmail("rahul.test@example.com");
        savedUser.setUserType("CANDIDATE");
        savedUser.setTenantId(TENANT);
        savedUser.setActive(true);
        savedUser.setVerified(false);

        when(userRepository.save(any(User.class))).thenReturn(savedUser);

        ProvisionCandidateResponse response = candidateActivationService.provisionCandidate(request, TENANT);
        assertNotNull(response);
        assertEquals("CREATED", response.status());
        assertEquals(42, response.userId());
        assertTrue(response.tokenGenerated());

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User createdUser = userCaptor.getValue();
        assertEquals("rahul.test@example.com", createdUser.getEmail());
        assertEquals(101, createdUser.getCandidateId());
        assertEquals("Rahul Sharma", createdUser.getName());
        assertEquals("CANDIDATE", createdUser.getUserType());
        assertFalse(createdUser.getVerified());
        assertTrue(createdUser.getActive());

        verify(tokenRepository).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void provisionCandidate_isIdempotent_reusesExistingPendingUserWithActiveToken() {
        ProvisionCandidateRequest request = new ProvisionCandidateRequest(
                101,
                "rahul.idempotent@example.com",
                "Rahul Sharma",
                TENANT
        );

        User existingUser = new User();
        existingUser.setId(42);
        existingUser.setName("Rahul Sharma");
        existingUser.setUsername("rahul.idempotent@example.com");
        existingUser.setEmail("rahul.idempotent@example.com");
        existingUser.setUserType("CANDIDATE");
        existingUser.setTenantId(TENANT);
        existingUser.setActive(true);
        existingUser.setVerified(false);
        existingUser.setCandidateId(101);

        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "rahul.idempotent@example.com"))
                .thenReturn(List.of(existingUser));

        CandidateActivationToken unexpiredToken = new CandidateActivationToken();
        unexpiredToken.setUserId(42);
        unexpiredToken.setTenantId(TENANT);
        unexpiredToken.setTokenHash("existing-hash");
        unexpiredToken.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));

        when(tokenRepository.findFirstByUserIdAndTenantIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(42), eq(TENANT), any()
        )).thenReturn(Optional.of(unexpiredToken));

        ProvisionCandidateResponse response = candidateActivationService.provisionCandidate(request, TENANT);
        assertEquals("PENDING_ACTIVATION", response.status());
        assertEquals(42, response.userId());
        assertFalse(response.tokenGenerated());

        // Must not create new User
        verify(userRepository, never()).save(any(User.class));
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void provisionCandidate_whenAlreadyVerified_returnsAlreadyActive() {
        ProvisionCandidateRequest request = new ProvisionCandidateRequest(
                102,
                "verified.candidate@example.com",
                "Verified Candidate",
                TENANT
        );

        User existingUser = new User();
        existingUser.setId(42);
        existingUser.setUsername("verified.candidate@example.com");
        existingUser.setEmail("verified.candidate@example.com");
        existingUser.setUserType("CANDIDATE");
        existingUser.setTenantId(TENANT);
        existingUser.setActive(true);
        existingUser.setVerified(true);
        existingUser.setCandidateId(102);

        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "verified.candidate@example.com"))
                .thenReturn(List.of(existingUser));

        ProvisionCandidateResponse response = candidateActivationService.provisionCandidate(request, TENANT);
        assertEquals("ALREADY_ACTIVE", response.status());
        assertFalse(response.tokenGenerated());
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void activateCandidate_withValidToken_activatesUserAndSetsPassword() {
        String rawToken = "valid-raw-activation-token-string";
        String tokenHash = candidateActivationService.hashToken(rawToken);

        User user = new User();
        user.setId(55);
        user.setUsername("candidate@example.com");
        user.setEmail("candidate@example.com");
        user.setUserType("CANDIDATE");
        user.setTenantId(TENANT);
        user.setActive(true);
        user.setVerified(false);

        CandidateActivationToken token = new CandidateActivationToken();
        token.setId(java.util.UUID.randomUUID());
        token.setUserId(55);
        token.setTenantId(TENANT);
        token.setTokenHash(tokenHash);
        token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
        token.setUsedAt(null);

        when(tokenRepository.findByTokenHash(tokenHash)).thenReturn(Optional.of(token));
        when(userRepository.findById(55)).thenReturn(Optional.of(user));
        when(passwordEncoder.encode("StrongPass123!")).thenReturn("bcrypt-new-hashed-password");

        ActivateCandidateRequest request = new ActivateCandidateRequest(
                rawToken,
                "StrongPass123!",
                "StrongPass123!"
        );

        String result = candidateActivationService.activateCandidate(request);
        assertNotNull(result);
        assertTrue(result.contains("activated successfully"));

        // Verify User state
        assertTrue(user.getVerified());
        assertEquals("bcrypt-new-hashed-password", user.getPassword());
        verify(userRepository).save(user);

        // Verify Token state
        assertNotNull(token.getUsedAt());
        verify(tokenRepository).save(token);
    }

    @Test
    void activateCandidate_tokenCannotBeReused() {
        String rawToken = "already-used-raw-token";
        String tokenHash = candidateActivationService.hashToken(rawToken);

        CandidateActivationToken token = new CandidateActivationToken();
        token.setId(java.util.UUID.randomUUID());
        token.setUserId(55);
        token.setTenantId(TENANT);
        token.setTokenHash(tokenHash);
        token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
        token.setUsedAt(OffsetDateTime.now(ZoneOffset.UTC).minusHours(1)); // Already used

        when(tokenRepository.findByTokenHash(tokenHash)).thenReturn(Optional.of(token));

        ActivateCandidateRequest request = new ActivateCandidateRequest(
                rawToken,
                "StrongPass123!",
                "StrongPass123!"
        );

        AuthException ex = assertThrows(AuthException.class, () ->
                candidateActivationService.activateCandidate(request)
        );
        assertEquals("TOKEN_ALREADY_USED", ex.getErrorCode());
        verify(userRepository, never()).save(any());
    }

    @Test
    void activateCandidate_expiredToken_fails() {
        String rawToken = "expired-raw-token";
        String tokenHash = candidateActivationService.hashToken(rawToken);

        CandidateActivationToken token = new CandidateActivationToken();
        token.setId(java.util.UUID.randomUUID());
        token.setUserId(55);
        token.setTenantId(TENANT);
        token.setTokenHash(tokenHash);
        token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).minusHours(2)); // Expired
        token.setUsedAt(null);

        when(tokenRepository.findByTokenHash(tokenHash)).thenReturn(Optional.of(token));

        ActivateCandidateRequest request = new ActivateCandidateRequest(
                rawToken,
                "StrongPass123!",
                "StrongPass123!"
        );

        AuthException ex = assertThrows(AuthException.class, () ->
                candidateActivationService.activateCandidate(request)
        );
        assertEquals("TOKEN_EXPIRED", ex.getErrorCode());
        verify(userRepository, never()).save(any());
    }

    @Test
    void activateCandidate_invalidToken_fails() {
        when(tokenRepository.findByTokenHash(anyString())).thenReturn(Optional.empty());

        ActivateCandidateRequest request = new ActivateCandidateRequest(
                "non-existent-token",
                "StrongPass123!",
                "StrongPass123!"
        );

        AuthException ex = assertThrows(AuthException.class, () ->
                candidateActivationService.activateCandidate(request)
        );
        assertEquals("TOKEN_INVALID", ex.getErrorCode());
    }

    @Test
    void activateCandidate_mismatchedPassword_throwsBadRequest() {
        ActivateCandidateRequest request = new ActivateCandidateRequest(
                "token",
                "Password123!",
                "DifferentPassword123!"
        );

        assertThrows(BadRequestException.class, () ->
                candidateActivationService.activateCandidate(request)
        );
    }

    // ------------------------------------------------- provisioning security

    private static User account(int id, String email, String userType, String tenantId, boolean verified) {
        User user = new User();
        user.setId(id);
        user.setUsername(email);
        user.setEmail(email);
        user.setName("Account " + id);
        user.setUserType(userType);
        user.setTenantId(tenantId);
        user.setActive(true);
        user.setVerified(verified);
        user.setPassword("original-hash-" + id);
        return user;
    }

    private static ProvisionCandidateRequest provisionRequest(String email, String tenantId) {
        return new ProvisionCandidateRequest(101, email, "Candidate", tenantId);
    }

    // ===================================================== revokePendingActivation

    @Test
    void revokePendingActivation_revokesUsableTokens_withoutIssuingNotifyingOrChangingTheAccount() {
        User pending = account(60, "revoke.pending@example.com", "CANDIDATE", TENANT, false);
        when(userRepository.findByIdAndTenantId(60, TENANT)).thenReturn(Optional.of(pending));
        when(tokenRepository.revokeUsableTokens(eq(60), eq(TENANT), any(OffsetDateTime.class))).thenReturn(1);

        assertEquals(1, candidateActivationService.revokePendingActivation(60, TENANT));

        verify(tokenRepository).revokeUsableTokens(eq(60), eq(TENANT), any(OffsetDateTime.class));
        verify(tokenRepository, never()).saveAndFlush(any());
        verifyNoInteractions(activationNotifications);
        verify(userRepository, never()).save(any());
        verify(userRepository, never()).saveAndFlush(any());
        assertFalse(pending.getVerified(), "the account stays pending");
        assertTrue(pending.getActive());
    }

    @Test
    void revokePendingActivation_isIdempotent() {
        User pending = account(61, "revoke.again@example.com", "CANDIDATE", TENANT, false);
        when(userRepository.findByIdAndTenantId(61, TENANT)).thenReturn(Optional.of(pending));
        when(tokenRepository.revokeUsableTokens(eq(61), eq(TENANT), any(OffsetDateTime.class))).thenReturn(1, 0);

        assertEquals(1, candidateActivationService.revokePendingActivation(61, TENANT));
        assertEquals(0, candidateActivationService.revokePendingActivation(61, TENANT));
        verifyNoInteractions(activationNotifications);
    }

    @Test
    void revokePendingActivation_refusesEverythingButAPendingCandidateOfTheCallersTenant_withTheSameNotFound() {
        // Unknown, or another tenant's (the lookup is tenant scoped, so both miss).
        when(userRepository.findByIdAndTenantId(70, TENANT)).thenReturn(Optional.empty());
        // Staff accounts.
        when(userRepository.findByIdAndTenantId(71, TENANT))
                .thenReturn(Optional.of(account(71, "revoke.recruiter@example.com", "RECRUITER", TENANT, true)));
        when(userRepository.findByIdAndTenantId(72, TENANT))
                .thenReturn(Optional.of(account(72, "revoke.management@example.com", "MANAGEMENT", TENANT, false)));
        // A candidate that has already activated.
        when(userRepository.findByIdAndTenantId(73, TENANT))
                .thenReturn(Optional.of(account(73, "revoke.active@example.com", "CANDIDATE", TENANT, true)));

        java.util.Set<String> messages = new java.util.HashSet<>();
        for (Integer userId : new Integer[]{70, 71, 72, 73, null}) {
            com.handigital.talenthiring.authservice.exception.NotFoundException refused = assertThrows(
                    com.handigital.talenthiring.authservice.exception.NotFoundException.class,
                    () -> candidateActivationService.revokePendingActivation(userId, TENANT));
            messages.add(refused.getMessage());
        }

        assertEquals(1, messages.size(), "every refusal must look the same: " + messages);
        verify(tokenRepository, never()).revokeUsableTokens(any(), any(), any());
        verifyNoInteractions(activationNotifications);
        verify(userRepository, never()).save(any());
    }

    @Test
    void revokePendingActivation_requiresTheCallersTenant() {
        assertThrows(AuthException.class, () -> candidateActivationService.revokePendingActivation(60, null));
        assertThrows(AuthException.class, () -> candidateActivationService.revokePendingActivation(60, " "));
        verifyNoInteractions(userRepository, tokenRepository, activationNotifications);
    }

    @Test
    void activation_withARevokedToken_isRefused_andTheAccountStaysPending() {
        String rawToken = "revoked-raw-token-value-for-unit-test";
        User pending = account(62, "revoked.token@example.com", "CANDIDATE", TENANT, false);
        CandidateActivationToken revoked = new CandidateActivationToken();
        revoked.setId(java.util.UUID.randomUUID());
        revoked.setUserId(62);
        revoked.setTenantId(TENANT);
        revoked.setTokenHash(candidateActivationService.hashToken(rawToken));
        revoked.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
        revoked.setRevokedAt(OffsetDateTime.now(ZoneOffset.UTC));
        when(tokenRepository.findByTokenHash(revoked.getTokenHash())).thenReturn(Optional.of(revoked));

        AuthException refused = assertThrows(AuthException.class, () -> candidateActivationService.activateCandidate(
                new ActivateCandidateRequest(rawToken, "StrongPass123!", "StrongPass123!")));

        assertEquals("TOKEN_SUPERSEDED", refused.getErrorCode());
        assertNull(revoked.getUsedAt());
        assertFalse(pending.getVerified());
        verify(userRepository, never()).save(any());
    }

    private void assertUntouched(User user, int id, boolean verified) {
        assertEquals("original-hash-" + id, user.getPassword());
        if (!"CANDIDATE".equals(user.getUserType())) {
            assertNull(user.getCandidateId(), "a non-candidate account must never receive a candidate mapping");
        }
        verify(userRepository, never()).saveAndFlush(any(User.class));
        assertEquals(verified, user.getVerified());
        verify(userRepository, never()).save(any(User.class));
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
        verify(passwordEncoder, never()).encode(any());
        verify(activationNotifications, never()).enqueue(any(), any(), any(), anyLong());
    }

    @Test
    void provisionCandidate_requestTenantDifferentFromCaller_isRejectedWithoutLookup() {
        TenantMismatchException ex = assertThrows(TenantMismatchException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("x@example.com", "other-tenant"), TENANT));

        assertEquals("TENANT_MISMATCH", ex.getErrorCode());
        verifyNoInteractions(userRepository, tokenRepository, passwordEncoder);
    }

    @Test
    void provisionCandidate_withoutTrustedTenant_isRejected() {
        assertThrows(AuthException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("x@example.com", TENANT), null));
        assertThrows(AuthException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("x@example.com", TENANT), " "));
        verifyNoInteractions(userRepository, tokenRepository, passwordEncoder);
    }

    @Test
    void provisionCandidate_usesTrustedTenantWhenRequestTenantBlank() {
        ProvisionCandidateRequest request = new ProvisionCandidateRequest(101, "blank.tenant@example.com", "C", " ");
        when(passwordEncoder.encode(any())).thenReturn("placeholder");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(9);
            return u;
        });

        ProvisionCandidateResponse response = candidateActivationService.provisionCandidate(request, TENANT);

        assertEquals("CREATED", response.status());
        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertEquals(TENANT, saved.getValue().getTenantId());
        ArgumentCaptor<CandidateActivationToken> token = ArgumentCaptor.forClass(CandidateActivationToken.class);
        verify(tokenRepository).saveAndFlush(token.capture());
        assertEquals(TENANT, token.getValue().getTenantId());
    }

    @Test
    void provisionCandidate_neverPerformsGlobalUsernameLookup() {
        when(passwordEncoder.encode(any())).thenReturn("placeholder");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(10);
            return u;
        });

        candidateActivationService.provisionCandidate(provisionRequest("Mixed.Case@Example.com ", TENANT), TENANT);

        verify(userRepository).findAllByTenantIdAndEmailIgnoreCase(TENANT, "mixed.case@example.com");
        verify(userRepository).findByUsernameAndTenantId("mixed.case@example.com", TENANT);
        verify(userRepository, never()).findByUsername(any());
        verify(userRepository, never()).findByEmail(any());
        verify(userRepository, never()).findByTenantIdAndEmail(any(), any());
    }

    @Test
    void provisionCandidate_staffAccountWithSameEmail_isRejectedAndUntouched() {
        User staff = account(5, "shared@example.com", "RECRUITER", TENANT, false);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "shared@example.com"))
                .thenReturn(List.of(staff));

        ConflictException ex = assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("shared@example.com", TENANT), TENANT));

        assertEquals("CONFLICT", ex.getErrorCode());
        assertUntouched(staff, 5, false);
    }

    @Test
    void provisionCandidate_adminAndManagementAccounts_areRejectedAndUntouched() {
        for (String adminType : List.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER", "HIRING_MANAGER", "INTERVIEW_PANELIST")) {
            User admin = account(6, "boss@example.com", adminType, TENANT, true);
            when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "boss@example.com"))
                    .thenReturn(List.of(admin));

            assertThrows(ConflictException.class, () ->
                    candidateActivationService.provisionCandidate(provisionRequest("boss@example.com", TENANT), TENANT),
                    adminType);
            assertUntouched(admin, 6, true);
        }
    }

    @Test
    void provisionCandidate_staffMatchedByUsername_isRejectedAndUntouched() {
        User staff = account(7, "login@example.com", "RECRUITER", TENANT, false);
        staff.setEmail("different@example.com");
        when(userRepository.findByUsernameAndTenantId("login@example.com", TENANT)).thenReturn(Optional.of(staff));

        assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("login@example.com", TENANT), TENANT));
        assertUntouched(staff, 7, false);
    }

    @Test
    void provisionCandidate_staffAlongsideCandidateWithSameEmail_isRejected() {
        User candidate = account(8, "both@example.com", "CANDIDATE", TENANT, false);
        User staff = account(9, "both@example.com", "RECRUITER", TENANT, true);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "both@example.com"))
                .thenReturn(List.of(candidate, staff));

        assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("both@example.com", TENANT), TENANT));
        assertUntouched(candidate, 8, false);
        assertUntouched(staff, 9, true);
    }

    @Test
    void provisionCandidate_twoCandidateAccountsForOneEmail_isRejected() {
        User first = account(11, "dup@example.com", "CANDIDATE", TENANT, false);
        User second = account(12, "DUP@example.com", "CANDIDATE", TENANT, false);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "dup@example.com"))
                .thenReturn(List.of(first, second));

        assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("dup@example.com", TENANT), TENANT));
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void provisionCandidate_usernameTakenInAnotherTenant_isRejectedWithoutToken() {
        when(passwordEncoder.encode(any())).thenReturn("placeholder");
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint"));

        assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("elsewhere@example.com", TENANT), TENANT));

        verify(userRepository, never()).findByUsername(any());
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void provisionCandidate_pendingCandidateWithExpiredToken_getsNewTokenWithoutPasswordReset() {
        User pending = account(13, "pending@example.com", "CANDIDATE", TENANT, false);
        pending.setCandidateId(101);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "pending@example.com"))
                .thenReturn(List.of(pending));
        when(userRepository.findByUsernameAndTenantId("pending@example.com", TENANT))
                .thenReturn(Optional.of(pending));

        ProvisionCandidateResponse response =
                candidateActivationService.provisionCandidate(provisionRequest("pending@example.com", TENANT), TENANT);

        assertEquals("ACTIVATION_TOKEN_CREATED", response.status());
        assertEquals(13, response.userId());
        assertTrue(response.tokenGenerated());
        assertEquals("original-hash-13", pending.getPassword());
        assertFalse(pending.getVerified());
        verify(userRepository, never()).save(any(User.class));
        verify(userRepository, never()).saveAndFlush(any(User.class));
        verify(passwordEncoder, never()).encode(any());

        ArgumentCaptor<CandidateActivationToken> token = ArgumentCaptor.forClass(CandidateActivationToken.class);
        verify(tokenRepository).saveAndFlush(token.capture());
        assertEquals(13, token.getValue().getUserId());
        assertEquals(TENANT, token.getValue().getTenantId());
        assertEquals(43, token.getValue().getTokenHash().length());
    }

    @Test
    void provisionCandidate_existingCandidateIsIdempotentAcrossCalls() {
        User active = account(14, "again@example.com", "CANDIDATE", TENANT, true);
        active.setCandidateId(101);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "again@example.com"))
                .thenReturn(List.of(active));

        ProvisionCandidateResponse first =
                candidateActivationService.provisionCandidate(provisionRequest("again@example.com", TENANT), TENANT);
        ProvisionCandidateResponse second =
                candidateActivationService.provisionCandidate(provisionRequest("again@example.com", TENANT), TENANT);

        assertEquals("ALREADY_ACTIVE", first.status());
        assertEquals(first, second);
        assertUntouched(active, 14, true);
    }

    // ---------------------------------------------- candidate identity link

    @Test
    void provisionCandidate_requiresValidCandidateId() {
        for (Integer bad : java.util.Arrays.asList(null, 0, -5)) {
            assertThrows(BadRequestException.class, () -> candidateActivationService.provisionCandidate(
                    new ProvisionCandidateRequest(bad, "x@example.com", "C", TENANT), TENANT));
        }
        verifyNoInteractions(userRepository, tokenRepository, passwordEncoder);
    }

    @Test
    void provisionCandidate_existingAccountBoundToDifferentCandidate_isRejectedAndMappingKept() {
        User bound = account(40, "bound@example.com", "CANDIDATE", TENANT, true);
        bound.setCandidateId(777);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "bound@example.com"))
                .thenReturn(List.of(bound));

        ConflictException ex = assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("bound@example.com", TENANT), TENANT));

        assertEquals(CandidateActivationService.IDENTITY_CONFLICT_MESSAGE, ex.getMessage());
        assertEquals(777, bound.getCandidateId());
        assertUntouched(bound, 40, true);
    }

    @Test
    void provisionCandidate_candidateAlreadyBoundToAnotherAccount_newEmailIsRejected() {
        User other = account(41, "old.address@example.com", "CANDIDATE", TENANT, true);
        other.setCandidateId(101);
        when(userRepository.findByTenantIdAndCandidateId(TENANT, 101)).thenReturn(Optional.of(other));

        assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("new.address@example.com", TENANT), TENANT));

        verify(userRepository, never()).save(any(User.class));
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void provisionCandidate_candidateBoundElsewhere_cannotBindASecondAccount() {
        User unbound = account(42, "second@example.com", "CANDIDATE", TENANT, false);
        User owner = account(43, "first@example.com", "CANDIDATE", TENANT, true);
        owner.setCandidateId(101);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "second@example.com"))
                .thenReturn(List.of(unbound));
        when(userRepository.findByTenantIdAndCandidateId(TENANT, 101)).thenReturn(Optional.of(owner));

        assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("second@example.com", TENANT), TENANT));

        assertNull(unbound.getCandidateId());
        assertUntouched(unbound, 42, false);
    }

    @Test
    void provisionCandidate_legacyUnboundPendingAccount_isBoundOnExplicitProvisioning() {
        User legacy = account(44, "legacy@example.com", "CANDIDATE", TENANT, false);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "legacy@example.com"))
                .thenReturn(List.of(legacy));

        ProvisionCandidateResponse response =
                candidateActivationService.provisionCandidate(provisionRequest("legacy@example.com", TENANT), TENANT);

        assertEquals("ACTIVATION_TOKEN_CREATED", response.status());
        assertEquals(101, legacy.getCandidateId());
        assertEquals("original-hash-44", legacy.getPassword());
        verify(userRepository).saveAndFlush(legacy);
    }

    @Test
    void provisionCandidate_legacyUnboundVerifiedAccount_isBoundAndStaysActive() {
        User legacy = account(45, "legacy.active@example.com", "CANDIDATE", TENANT, true);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "legacy.active@example.com"))
                .thenReturn(List.of(legacy));

        ProvisionCandidateResponse response = candidateActivationService.provisionCandidate(
                provisionRequest("legacy.active@example.com", TENANT), TENANT);

        assertEquals("ALREADY_ACTIVE", response.status());
        assertEquals(101, legacy.getCandidateId());
        assertTrue(legacy.getVerified());
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void provisionCandidate_concurrentBindingConflict_isRejectedWithoutToken() {
        User legacy = account(46, "race@example.com", "CANDIDATE", TENANT, false);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "race@example.com"))
                .thenReturn(List.of(legacy));
        when(userRepository.saveAndFlush(legacy))
                .thenThrow(new DataIntegrityViolationException("uq_users_tenant_candidate_id"));

        assertThrows(ConflictException.class, () ->
                candidateActivationService.provisionCandidate(provisionRequest("race@example.com", TENANT), TENANT));
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void provisionCandidate_boundAccountRepeated_createsNoNewMapping() {
        User bound = account(47, "repeat@example.com", "CANDIDATE", TENANT, true);
        bound.setCandidateId(101);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "repeat@example.com"))
                .thenReturn(List.of(bound));
        when(userRepository.findByTenantIdAndCandidateId(TENANT, 101)).thenReturn(Optional.of(bound));

        for (int i = 0; i < 3; i++) {
            assertEquals("ALREADY_ACTIVE", candidateActivationService.provisionCandidate(
                    provisionRequest("repeat@example.com", TENANT), TENANT).status());
        }
        assertUntouched(bound, 47, true);
    }

    @Test
    void provisionCandidate_mappingLookupIsScopedToTrustedTenant() {
        when(passwordEncoder.encode(any())).thenReturn("placeholder");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(48);
            return u;
        });

        candidateActivationService.provisionCandidate(provisionRequest("scoped@example.com", TENANT), TENANT);

        verify(userRepository).findByTenantIdAndCandidateId(TENANT, 101);
        verify(userRepository, never()).findByTenantIdAndCandidateId(eq("other-tenant"), any());
    }

    // --------------------------------------------------- activation security

    @Test
    void activateCandidate_tokenBoundToStaffAccount_isRejectedAndAccountUntouched() {
        String rawToken = "token-bound-to-staff";
        CandidateActivationToken token = new CandidateActivationToken();
        token.setId(java.util.UUID.randomUUID());
        token.setUserId(20);
        token.setTenantId(TENANT);
        token.setTokenHash(candidateActivationService.hashToken(rawToken));
        token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
        User staff = account(20, "staff@example.com", "SYSTEM_ADMIN", TENANT, false);

        when(tokenRepository.findByTokenHash(token.getTokenHash())).thenReturn(Optional.of(token));
        when(userRepository.findById(20)).thenReturn(Optional.of(staff));

        AuthException ex = assertThrows(AuthException.class, () -> candidateActivationService.activateCandidate(
                new ActivateCandidateRequest(rawToken, "StrongPass123!", "StrongPass123!")));

        assertEquals("TOKEN_INVALID", ex.getErrorCode());
        assertEquals("original-hash-20", staff.getPassword());
        assertFalse(staff.getVerified());
        assertNull(token.getUsedAt());
        verify(userRepository, never()).save(any());
        verify(tokenRepository, never()).save(any());
    }

    @Test
    void activateCandidate_tokenTenantDifferentFromAccountTenant_isRejected() {
        String rawToken = "token-cross-tenant";
        CandidateActivationToken token = new CandidateActivationToken();
        token.setId(java.util.UUID.randomUUID());
        token.setUserId(21);
        token.setTenantId(TENANT);
        token.setTokenHash(candidateActivationService.hashToken(rawToken));
        token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
        User otherTenantCandidate = account(21, "c@example.com", "CANDIDATE", "another-tenant", false);

        when(tokenRepository.findByTokenHash(token.getTokenHash())).thenReturn(Optional.of(token));
        when(userRepository.findById(21)).thenReturn(Optional.of(otherTenantCandidate));

        assertThrows(AuthException.class, () -> candidateActivationService.activateCandidate(
                new ActivateCandidateRequest(rawToken, "StrongPass123!", "StrongPass123!")));
        verify(userRepository, never()).save(any());
    }

    // ------------------------------------------- activation notification (Step 3)

    private void savedNewUser(int id) {
        when(passwordEncoder.encode(any())).thenReturn("placeholder");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            u.setId(id);
            return u;
        });
    }

    @Test
    void newAccount_issuesDerivedTokenAndQueuesExactlyOneNotification() {
        savedNewUser(60);

        candidateActivationService.provisionCandidate(provisionRequest("notify.new@example.com", TENANT), TENANT);

        ArgumentCaptor<CandidateActivationToken> token = ArgumentCaptor.forClass(CandidateActivationToken.class);
        verify(tokenRepository).saveAndFlush(token.capture());
        CandidateActivationToken issued = token.getValue();
        assertTrue(ActivationTokenDeriver.LINK_REF.matcher(issued.getLinkRef()).matches());
        assertNotNull(issued.getTokenSeed());
        String raw = tokenDeriver.rawToken(issued.getTokenSeed());
        assertEquals(candidateActivationService.hashToken(raw), issued.getTokenHash(),
                "the stored hash must be the hash of the token derived from the stored seed");
        assertEquals(43, raw.length());

        ArgumentCaptor<User> account = ArgumentCaptor.forClass(User.class);
        verify(activationNotifications, times(1)).enqueue(account.capture(), eq(issued), eq(raw), eq(48L));
        assertEquals(101, account.getValue().getCandidateId());
        verify(tokenRepository).revokeUsableTokens(60, TENANT, issued.getCreatedAt());
    }

    @Test
    void alreadyActive_andPendingWithLiveToken_queueNoNotification() {
        User active = account(61, "active.n@example.com", "CANDIDATE", TENANT, true);
        active.setCandidateId(101);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "active.n@example.com"))
                .thenReturn(List.of(active));
        assertEquals("ALREADY_ACTIVE", candidateActivationService.provisionCandidate(
                provisionRequest("active.n@example.com", TENANT), TENANT).status());

        User pending = account(62, "pending.n@example.com", "CANDIDATE", TENANT, false);
        pending.setCandidateId(101);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "pending.n@example.com"))
                .thenReturn(List.of(pending));
        CandidateActivationToken live = new CandidateActivationToken();
        live.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(10));
        when(tokenRepository.findFirstByUserIdAndTenantIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(
                eq(62), eq(TENANT), any())).thenReturn(Optional.of(live));
        for (int i = 0; i < 3; i++) {
            assertEquals("PENDING_ACTIVATION", candidateActivationService.provisionCandidate(
                    provisionRequest("pending.n@example.com", TENANT), TENANT).status());
        }

        verifyNoInteractions(activationNotifications);
        verify(tokenRepository, never()).saveAndFlush(any(CandidateActivationToken.class));
    }

    @Test
    void staffAndConflictingAccounts_queueNoNotification() {
        User staff = account(63, "staff.n@example.com", "RECRUITER", TENANT, false);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "staff.n@example.com"))
                .thenReturn(List.of(staff));
        assertThrows(ConflictException.class, () -> candidateActivationService.provisionCandidate(
                provisionRequest("staff.n@example.com", TENANT), TENANT));

        assertThrows(TenantMismatchException.class, () -> candidateActivationService.provisionCandidate(
                provisionRequest("x.n@example.com", "other-tenant"), TENANT));

        verifyNoInteractions(activationNotifications);
    }

    @Test
    void expiredTokenRefresh_supersedesOldTokens_andQueuesNotificationForTheNewToken() {
        User pending = account(64, "refresh.n@example.com", "CANDIDATE", TENANT, false);
        pending.setCandidateId(101);
        when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "refresh.n@example.com"))
                .thenReturn(List.of(pending));
        when(tokenRepository.revokeUsableTokens(eq(64), eq(TENANT), any())).thenReturn(1);

        candidateActivationService.provisionCandidate(provisionRequest("refresh.n@example.com", TENANT), TENANT);
        candidateActivationService.provisionCandidate(provisionRequest("refresh.n@example.com", TENANT), TENANT);

        ArgumentCaptor<CandidateActivationToken> tokens = ArgumentCaptor.forClass(CandidateActivationToken.class);
        verify(tokenRepository, times(2)).saveAndFlush(tokens.capture());
        CandidateActivationToken first = tokens.getAllValues().get(0);
        CandidateActivationToken second = tokens.getAllValues().get(1);
        assertNotEquals(first.getLinkRef(), second.getLinkRef(), "a new token must get a new link reference");
        assertNotEquals(first.getTokenSeed(), second.getTokenSeed());
        assertNotEquals(first.getTokenHash(), second.getTokenHash());

        verify(activationNotifications).enqueue(any(), eq(first), any(), anyLong());
        verify(activationNotifications).enqueue(any(), eq(second), any(), anyLong());
        // Each issue supersedes whatever was still usable before inserting the new token.
        verify(tokenRepository, times(2)).revokeUsableTokens(eq(64), eq(TENANT), any());
    }

    @Test
    void notificationEnqueueFailure_failsProvisioning() {
        savedNewUser(65);
        when(activationNotifications.enqueue(any(), any(), any(), anyLong()))
                .thenThrow(new IllegalStateException("outbox unavailable"));

        // Propagates, so @Transactional rolls the account and token back with it.
        assertThrows(IllegalStateException.class, () -> candidateActivationService.provisionCandidate(
                provisionRequest("atomic.n@example.com", TENANT), TENANT));
    }

    @Test
    void activateCandidate_supersededToken_isRefusedAndAccountUntouched() {
        String rawToken = tokenDeriver.rawToken(tokenDeriver.newSeed());
        CandidateActivationToken token = new CandidateActivationToken();
        token.setId(java.util.UUID.randomUUID());
        token.setUserId(66);
        token.setTenantId(TENANT);
        token.setTokenHash(candidateActivationService.hashToken(rawToken));
        token.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
        token.setRevokedAt(OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1));
        when(tokenRepository.findByTokenHash(token.getTokenHash())).thenReturn(Optional.of(token));

        AuthException ex = assertThrows(AuthException.class, () -> candidateActivationService.activateCandidate(
                new ActivateCandidateRequest(rawToken, "StrongPass123!", "StrongPass123!")));

        assertEquals("TOKEN_SUPERSEDED", ex.getErrorCode());
        verify(userRepository, never()).findById(any());
        verify(userRepository, never()).save(any());
        assertNull(token.getUsedAt());
    }

    // ------------------------------------------------------- token logging

    /**
     * Checks both channels a secret could leak through: Logback events AND the
     * process's raw stdout/stderr (OutputCaptureExtension), so a System.out/err
     * print — which never reaches a Logback appender — is caught too.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void rawActivationTokenAndPassword_areNeverLogged(CapturedOutput output) {
        // Capture every raw token the service generates: hashToken is the one
        // place a freshly generated raw token passes through.
        CandidateActivationService spy = spy(candidateActivationService);
        List<String> rawTokens = new java.util.ArrayList<>();
        doAnswer(invocation -> {
            rawTokens.add(invocation.getArgument(0));
            return invocation.callRealMethod();
        }).when(spy).hashToken(anyString());

        ch.qos.logback.classic.Logger root = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ch.qos.logback.classic.Level previousLevel = root.getLevel();
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        root.addAppender(appender);
        root.setLevel(ch.qos.logback.classic.Level.TRACE);
        try {
            // New account -> token, then expired-token reissue -> token.
            when(passwordEncoder.encode(any())).thenReturn("placeholder");
            when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
                User u = invocation.getArgument(0);
                if (u.getId() == null) {
                    u.setId(30);
                }
                return u;
            });
            spy.provisionCandidate(provisionRequest("logged.new@example.com", TENANT), TENANT);

            User pending = account(31, "logged.pending@example.com", "CANDIDATE", TENANT, false);
            when(userRepository.findAllByTenantIdAndEmailIgnoreCase(TENANT, "logged.pending@example.com"))
                    .thenReturn(List.of(pending));
            spy.provisionCandidate(provisionRequest("logged.pending@example.com", TENANT), TENANT);

            assertEquals(2, rawTokens.size(), "both provisioning paths must generate a token");

            // Activation with a supplied raw token and password.
            String activationToken = rawTokens.get(0);
            String password = "Sup3r-Secret-Passw0rd!";
            CandidateActivationToken stored = new CandidateActivationToken();
            stored.setId(java.util.UUID.randomUUID());
            stored.setUserId(30);
            stored.setTenantId(TENANT);
            stored.setTokenHash(candidateActivationService.hashToken(activationToken));
            stored.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusHours(24));
            when(tokenRepository.findByTokenHash(stored.getTokenHash())).thenReturn(Optional.of(stored));
            when(userRepository.findById(30)).thenReturn(Optional.of(account(30, "logged.new@example.com", "CANDIDATE", TENANT, false)));
            spy.activateCandidate(new ActivateCandidateRequest(activationToken, password, password));

            // A refused activation must not echo the token either.
            assertThrows(AuthException.class, () -> spy.activateCandidate(
                    new ActivateCandidateRequest("unknown-raw-token-value-xyz", password, password)));

            // Revoking the pending account's token logs identifiers and a count only.
            when(userRepository.findByIdAndTenantId(31, TENANT)).thenReturn(Optional.of(pending));
            when(tokenRepository.revokeUsableTokens(eq(31), eq(TENANT), any(OffsetDateTime.class))).thenReturn(1);
            assertEquals(1, spy.revokePendingActivation(31, TENANT));
        } finally {
            root.detachAppender(appender);
            root.setLevel(previousLevel);
            appender.stop();
        }

        assertFalse(appender.list.isEmpty(), "expected the service to log its outcomes");
        for (ch.qos.logback.classic.spi.ILoggingEvent event : appender.list) {
            assertNoSecrets(event.getFormattedMessage(), rawTokens, "log event");
        }
        // Everything written to stdout/stderr during the test, including direct prints.
        assertNoSecrets(output.getAll(), rawTokens, "stdout/stderr");
    }

    /** Fails on any raw token or 12-char token fragment, password, activation URL or candidate email. */
    private static void assertNoSecrets(String text, List<String> rawTokens, String channel) {
        for (String raw : rawTokens) {
            assertFalse(text.contains(raw), "raw activation token written to " + channel);
            // No fragment either (any 12-char slice of the token).
            for (int i = 0; i + 12 <= raw.length(); i += 4) {
                assertFalse(text.contains(raw.substring(i, i + 12)), "token fragment written to " + channel);
            }
        }
        assertFalse(text.contains("unknown-raw-token-value-xyz"), "submitted token written to " + channel);
        assertFalse(text.contains("Sup3r-Secret-Passw0rd!"), "password written to " + channel);
        assertFalse(text.contains("/candidate/activate?token="), "activation URL written to " + channel);
        assertFalse(text.contains("logged.new@example.com"), "candidate email written to " + channel);
    }
}
