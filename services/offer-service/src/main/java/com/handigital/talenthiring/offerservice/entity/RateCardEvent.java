package com.handigital.talenthiring.offerservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One append-only history entry for a rate card. Never updated or deleted. */
@Entity
@Table(name = "rate_card_events")
public class RateCardEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "rate_card_id", nullable = false, updatable = false)
    private UUID rateCardId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 40, updatable = false)
    private RateCardEventAction action;

    @Column(name = "card_version", nullable = false, updatable = false)
    private int cardVersion;

    @Column(name = "actor_user_id", updatable = false)
    private Integer actorUserId;

    @Column(name = "actor_name", length = 255, updatable = false)
    private String actorName;

    @Column(name = "detail", length = 2000, updatable = false)
    private String detail;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected RateCardEvent() {
    }

    public RateCardEvent(RateCard card, RateCardEventAction action, Integer actorUserId, String actorName,
                         String detail) {
        this.tenantId = card.getTenantId();
        this.rateCardId = card.getId();
        this.action = action;
        this.cardVersion = card.getVersion();
        this.actorUserId = actorUserId;
        this.actorName = actorName;
        this.detail = detail == null ? null : (detail.length() > 2000 ? detail.substring(0, 2000) : detail);
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getRateCardId() {
        return rateCardId;
    }

    public RateCardEventAction getAction() {
        return action;
    }

    public int getCardVersion() {
        return cardVersion;
    }

    public Integer getActorUserId() {
        return actorUserId;
    }

    public String getActorName() {
        return actorName;
    }

    public String getDetail() {
        return detail;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
