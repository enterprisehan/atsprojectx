package com.handigital.talenthiring.interviewservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

/**
 * One panel attendee of an interview.
 *
 * email is what the frontend sends; userId is the auth-service user ID once
 * known. Both are scalar values — there is no relationship to auth-service's
 * User. tenantId is always copied from the owning interview.
 */
@Entity
@Table(
        name = "interview_attendees",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_interview_attendees_interview_email",
                        columnNames = {"interview_id", "email"})
        },
        indexes = {
                @Index(name = "ix_interview_attendees_tenant_user", columnList = "tenant_id,user_id"),
                @Index(name = "ix_interview_attendees_tenant_email", columnList = "tenant_id,email")
        }
)
public class InterviewAttendee {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "interview_id", nullable = false, updatable = false)
    private Interview interview;

    @Column(name = "user_id", updatable = false)
    private Integer userId;

    @Column(name = "email", nullable = false, length = 255, updatable = false)
    private String email;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected InterviewAttendee() {
    }

    InterviewAttendee(Interview interview, String email, Integer userId) {
        this.interview = interview;
        this.tenantId = interview.getTenantId();
        this.email = normalizeEmail(email);
        this.userId = userId;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = OffsetDateTime.now();
    }

    public static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * The one attendee identity rule. A stored user ID decides on its own, and
     * email is a fallback only for a row with no user ID, so an account can never
     * claim another account's seat by sharing its address.
     */
    public boolean matches(Integer candidateUserId, String candidateEmail) {
        if (userId != null) {
            return userId.equals(candidateUserId);
        }
        String normalized = normalizeEmail(candidateEmail);
        return normalized != null && !normalized.isEmpty() && normalized.equals(normalizeEmail(email));
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public Interview getInterview() {
        return interview;
    }

    public Integer getUserId() {
        return userId;
    }

    public String getEmail() {
        return email;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
