package com.handigital.talenthiring.authservice.security;

import com.handigital.talenthiring.authservice.entity.RefreshToken;
import com.handigital.talenthiring.authservice.exception.AuthException;
import com.handigital.talenthiring.authservice.repository.RefreshTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RefreshTokenServiceTest {

    private RefreshTokenRepository repository;
    private SecurityEventLogger securityEventLogger;
    private RefreshTokenRevoker refreshTokenRevoker;

    private RefreshTokenService service;

    @BeforeEach
    void setUp() {

        repository = mock(RefreshTokenRepository.class);
        securityEventLogger = mock(SecurityEventLogger.class);
        refreshTokenRevoker = mock(RefreshTokenRevoker.class);

        service = new RefreshTokenService(repository, securityEventLogger, refreshTokenRevoker, 30);
    }

    @Test
    void createRefreshToken_shouldCreateToken() {

        RefreshToken savedToken = new RefreshToken();

        savedToken.setUserId(1);
        savedToken.setId(100L);

        when(repository.save(any(RefreshToken.class)))
                .thenReturn(savedToken);

        RefreshTokenService.GeneratedRefreshToken result =
                service.createRefreshToken(1);

        assertNotNull(result);
        assertNotNull(result.rawToken());
        assertFalse(result.rawToken().isBlank());

        assertEquals(
                1,
                result.entity().getUserId()
        );

        verify(repository).save(any(RefreshToken.class));
    }

    @Test
    void hashToken_shouldReturnConsistentHash() {

        String token = "test-refresh-token";

        String hash1 = service.hashToken(token);
        String hash2 = service.hashToken(token);

        assertNotNull(hash1);
        assertEquals(hash1, hash2);
    }

    @Test
    void rotateRefreshToken_shouldRevokeOldAndCreateNewToken() {

        String rawToken = "existing-refresh-token";

        String tokenHash =
                service.hashToken(rawToken);

        OffsetDateTime now =
                OffsetDateTime.now(ZoneOffset.UTC);

        RefreshToken existingToken =
                new RefreshToken();

        existingToken.setId(10L);
        existingToken.setUserId(1);
        existingToken.setTokenHash(tokenHash);
        existingToken.setCreatedAt(now.minusDays(1));
        existingToken.setExpiresAt(now.plusDays(29));

        RefreshToken newToken =
                new RefreshToken();

        newToken.setId(11L);
        newToken.setUserId(1);

        when(repository.findByTokenHash(tokenHash))
                .thenReturn(Optional.of(existingToken));

        when(repository.save(any(RefreshToken.class)))
                .thenReturn(newToken)
                .thenReturn(existingToken);

        RefreshTokenService.GeneratedRefreshToken result =
                service.rotateRefreshToken(rawToken);

        assertNotNull(result);
        assertNotNull(result.rawToken());

        assertNotNull(existingToken.getRevokedAt());

        assertEquals(
                11L,
                existingToken.getReplacedByTokenId()
        );

        verify(repository)
                .findByTokenHash(tokenHash);

        verify(repository, atLeast(2))
                .save(any(RefreshToken.class));
    }

    @Test
    void rotateRefreshToken_shouldRejectUnknownToken() {

        String rawToken = "unknown-refresh-token";

        String tokenHash =
                service.hashToken(rawToken);

        when(repository.findByTokenHash(tokenHash))
                .thenReturn(Optional.empty());

        AuthException exception =
                assertThrows(
                        AuthException.class,
                        () -> service.rotateRefreshToken(rawToken)
                );

        assertEquals(
                "Invalid refresh token",
                exception.getMessage()
        );

        verify(repository)
                .findByTokenHash(tokenHash);
    }

    @Test
    void rotateRefreshToken_reuseOfRevokedToken_shouldRevokeAllUserSessions() {

        String rawToken = "revoked-refresh-token";
        String tokenHash = service.hashToken(rawToken);

        RefreshToken existingToken = new RefreshToken();
        existingToken.setId(20L);
        existingToken.setUserId(1);
        existingToken.setTokenHash(tokenHash);
        existingToken.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC).minusDays(1));
        existingToken.setExpiresAt(OffsetDateTime.now(ZoneOffset.UTC).plusDays(29));
        existingToken.setRevokedAt(OffsetDateTime.now(ZoneOffset.UTC));

        when(repository.findByTokenHash(tokenHash))
                .thenReturn(Optional.of(existingToken));

        AuthException exception = assertThrows(AuthException.class,
                () -> service.rotateRefreshToken(rawToken));

        assertEquals("REFRESH_TOKEN_REUSE_DETECTED", exception.getErrorCode());
        // The reuse branch must revoke every active session for the user via
        // RefreshTokenRevoker — a distinct bean specifically so the revocation
        // commits in its OWN transaction and survives the throw below (see
        // RefreshTokenRevoker's javadoc: self-invoking revokeAllForUser here
        // would have Spring silently roll it back the instant this method
        // throws, which is exactly the bug this test guards against).
        verify(refreshTokenRevoker).revokeAllForUser(1);
        verify(securityEventLogger).refreshTokenReuseDetected(1, null);

        // Never attempts to mint a replacement token for a reuse attempt.
        verify(repository, never()).save(argThat(t -> t != existingToken));
    }

    @Test
    void rotateRefreshToken_shouldRejectExpiredToken() {

        String rawToken = "expired-refresh-token";

        String tokenHash =
                service.hashToken(rawToken);

        RefreshToken existingToken =
                new RefreshToken();

        existingToken.setId(30L);
        existingToken.setUserId(1);
        existingToken.setTokenHash(tokenHash);
        existingToken.setCreatedAt(
                OffsetDateTime.now(ZoneOffset.UTC)
                        .minusDays(31)
        );
        existingToken.setExpiresAt(
                OffsetDateTime.now(ZoneOffset.UTC)
                        .minusDays(1)
        );

        when(repository.findByTokenHash(tokenHash))
                .thenReturn(Optional.of(existingToken));

        AuthException exception =
                assertThrows(
                        AuthException.class,
                        () -> service.rotateRefreshToken(rawToken)
                );

        assertEquals(
                "Refresh token has expired",
                exception.getMessage()
        );

        verify(repository)
                .findByTokenHash(tokenHash);

        verify(repository, never())
                .save(any(RefreshToken.class));
    }

    @Test
    void revokeAllForUser_shouldRevokeOnlyActiveSessions() {
        RefreshToken active = new RefreshToken();
        active.setId(1L);
        active.setUserId(5);

        when(repository.findByUserIdAndRevokedAtIsNull(5)).thenReturn(List.of(active));

        service.revokeAllForUser(5);

        assertNotNull(active.getRevokedAt());
        verify(repository).saveAll(List.of(active));
    }

    @Test
    void revokeByRawToken_unknownToken_shouldNotThrow() {
        when(repository.findByTokenHash(any())).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> service.revokeByRawToken("some-token"));
    }
}
