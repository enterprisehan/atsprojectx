package com.handigital.talenthiring.authservice.entity;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "candidate_activation_tokens",
        indexes = {
                @Index(name = "ix_candidate_activation_tokens_hash", columnList = "token_hash"),
                @Index(name = "ix_candidate_activation_tokens_user", columnList = "user_id"),
                @Index(name = "ix_candidate_activation_tokens_tenant", columnList = "tenant_id")
        }
)
public class CandidateActivationToken {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private Integer userId;

    @Column(name = "tenant_id", nullable = false, length = 100)
    private String tenantId;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;

    @Column(name = "used_at")
    private OffsetDateTime usedAt;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    // V8: the random seed the raw token is derived from (useless without Auth's
    // activation-link secret), and the opaque reference Notification stores.
    // Both null on tokens issued before V8.
    @Column(name = "token_seed", length = 64)
    private String tokenSeed;

    @Column(name = "link_ref", length = 100, unique = true)
    private String linkRef;

    // Set when a newer token supersedes this one for the same account.
    @Column(name = "revoked_at")
    private OffsetDateTime revokedAt;

    public String getTokenSeed() {
        return tokenSeed;
    }

    public void setTokenSeed(String tokenSeed) {
        this.tokenSeed = tokenSeed;
    }

    public String getLinkRef() {
        return linkRef;
    }

    public void setLinkRef(String linkRef) {
        this.linkRef = linkRef;
    }

    public OffsetDateTime getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(OffsetDateTime revokedAt) {
        this.revokedAt = revokedAt;
    }

    @Override
    public String toString() {
        return "CandidateActivationToken[id=" + id + ", userId=" + userId + ", hash, seed and linkRef redacted]";
    }

    public CandidateActivationToken() {
    }

    public CandidateActivationToken(Integer userId, String tenantId, String tokenHash, OffsetDateTime expiresAt) {
        this.userId = userId;
        this.tenantId = tenantId;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
        this.createdAt = OffsetDateTime.now();
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = OffsetDateTime.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public Integer getUserId() {
        return userId;
    }

    public void setUserId(Integer userId) {
        this.userId = userId;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public void setTokenHash(String tokenHash) {
        this.tokenHash = tokenHash;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public OffsetDateTime getUsedAt() {
        return usedAt;
    }

    public void setUsedAt(OffsetDateTime usedAt) {
        this.usedAt = usedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
