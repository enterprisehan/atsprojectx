package com.handigital.talenthiring.authservice.repository;

import com.handigital.talenthiring.authservice.entity.CandidateActivationToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

public interface CandidateActivationTokenRepository extends JpaRepository<CandidateActivationToken, UUID> {

    Optional<CandidateActivationToken> findByTokenHash(String tokenHash);

    /** The account's current usable token: unused, not superseded, unexpired. */
    Optional<CandidateActivationToken> findFirstByUserIdAndTenantIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(
            Integer userId,
            String tenantId,
            OffsetDateTime now
    );

    java.util.List<CandidateActivationToken> findByUserIdAndTenantIdOrderByCreatedAtDesc(
            Integer userId,
            String tenantId
    );

    /** The activation link resolver's lookup: tenant scoped, by opaque reference. */
    Optional<CandidateActivationToken> findByTenantIdAndLinkRef(String tenantId, String linkRef);

    /** Supersedes every still-usable token of the account before a new one is issued. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update CandidateActivationToken t set t.revokedAt = :now
            where t.userId = :userId and t.tenantId = :tenantId
              and t.usedAt is null and t.revokedAt is null
            """)
    int revokeUsableTokens(@Param("userId") Integer userId,
                           @Param("tenantId") String tenantId,
                           @Param("now") OffsetDateTime now);
}
