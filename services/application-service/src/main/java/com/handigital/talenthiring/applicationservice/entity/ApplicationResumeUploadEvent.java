package com.handigital.talenthiring.applicationservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One pending (or finished) resume upload to document-service — a row of
 * application_resume_upload_outbox (V13). Read-only here: the producer and the
 * relay change rows only through ApplicationResumeUploadOutboxRepository's
 * guarded statements, so the relay never loads the bytes into memory except
 * for the one row it is uploading, and bytes and status always change in the
 * same statement. content is present only while PENDING. Never logged:
 * toString() leaves out the filename and the bytes.
 */
@Entity
@Table(name = "application_resume_upload_outbox")
public class ApplicationResumeUploadEvent {

    public enum Status {
        PENDING,
        DELIVERED,
        FAILED
    }

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "original_filename", nullable = false, length = 255, updatable = false)
    private String originalFilename;

    @Column(name = "content", insertable = false, updatable = false)
    private byte[] content;

    @Column(name = "content_size", nullable = false, updatable = false)
    private Integer contentSize;

    @Column(name = "content_sha256", nullable = false, length = 64, updatable = false)
    private String contentSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20, insertable = false, updatable = false)
    private Status status;

    @Column(name = "attempts", nullable = false, insertable = false, updatable = false)
    private Integer attempts;

    @Column(name = "next_attempt_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "last_error_code", length = 80, insertable = false, updatable = false)
    private String lastErrorCode;

    @Column(name = "document_id", insertable = false, updatable = false)
    private UUID documentId;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "delivered_at", insertable = false, updatable = false)
    private OffsetDateTime deliveredAt;

    @Column(name = "failed_at", insertable = false, updatable = false)
    private OffsetDateTime failedAt;

    protected ApplicationResumeUploadEvent() {
    }

    public UUID getId() { return id; }
    public String getTenantId() { return tenantId; }
    public UUID getApplicationId() { return applicationId; }
    public String getOriginalFilename() { return originalFilename; }
    public byte[] getContent() { return content == null ? null : content.clone(); }
    public Integer getContentSize() { return contentSize; }
    public String getContentSha256() { return contentSha256; }
    public Status getStatus() { return status; }
    public Integer getAttempts() { return attempts; }
    public OffsetDateTime getNextAttemptAt() { return nextAttemptAt; }
    public String getLastErrorCode() { return lastErrorCode; }
    public UUID getDocumentId() { return documentId; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public OffsetDateTime getDeliveredAt() { return deliveredAt; }
    public OffsetDateTime getFailedAt() { return failedAt; }

    @Override
    public String toString() {
        return "ApplicationResumeUploadEvent[id=" + id + ", applicationId=" + applicationId + ", status=" + status
                + ", attempts=" + attempts + ", lastErrorCode=" + lastErrorCode + ", filename and content redacted]";
    }
}
