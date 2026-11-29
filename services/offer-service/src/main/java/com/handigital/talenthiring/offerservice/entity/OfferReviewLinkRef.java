package com.handigital.talenthiring.offerservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The Offer-owned meaning of one opaque review-link reference: which offer,
 * and which review-link version (the public-token JTI reserved for it). Only
 * linkRef ever leaves Offer Service; the JTI never does, and no token or URL
 * is stored at all. Immutable once written — issuing a new link elsewhere
 * never rewrites it. toString() never shows the JTI or the reference.
 */
@Entity
@Table(
        name = "offer_review_link_refs",
        indexes = {
                @Index(name = "ix_offer_review_link_refs_tenant_link_ref", columnList = "tenant_id,link_ref"),
                @Index(name = "ix_offer_review_link_refs_tenant_offer", columnList = "tenant_id,offer_id")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_offer_review_link_refs_link_ref", columnNames = "link_ref"),
                @UniqueConstraint(name = "uq_offer_review_link_refs_token_jti", columnNames = "token_jti")
        }
)
public class OfferReviewLinkRef {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "offer_id", nullable = false, updatable = false)
    private UUID offerId;

    @Column(name = "link_ref", nullable = false, length = 100, updatable = false)
    private String linkRef;

    @Column(name = "token_jti", nullable = false, length = 100, updatable = false)
    private String tokenJti;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected OfferReviewLinkRef() {
    }

    public static OfferReviewLinkRef reserve(String tenantId, UUID offerId, String linkRef, String tokenJti) {
        OfferReviewLinkRef ref = new OfferReviewLinkRef();
        ref.tenantId = tenantId;
        ref.offerId = offerId;
        ref.linkRef = linkRef;
        ref.tokenJti = tokenJti;
        return ref;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = OffsetDateTime.now();
    }

    /** Does this reference still name the offer's current review link (not superseded by a newer one)? */
    public boolean isCurrentFor(Offer offer) {
        return offer.getId().equals(offerId) && offer.getTenantId().equals(tenantId)
                && tokenJti.equals(offer.getPublicTokenJti());
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getOfferId() {
        return offerId;
    }

    public String getLinkRef() {
        return linkRef;
    }

    /** Offer-internal only. Never sent to another service, never logged. */
    public String getTokenJti() {
        return tokenJti;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public String toString() {
        return "OfferReviewLinkRef[offerId=" + offerId + ", linkRef and tokenJti redacted]";
    }
}
