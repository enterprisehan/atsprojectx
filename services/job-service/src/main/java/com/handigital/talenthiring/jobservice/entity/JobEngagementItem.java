package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

/**
 * One user-defined deliverable or acceptance criterion of a freelancer job
 * (V19). {@link Type} names form sections, not business choices, so it is a
 * code-level enum rather than a configurable option.
 */
@Entity
@Table(name = "job_engagement_items")
public class JobEngagementItem {

    public enum Type { DELIVERABLE, ACCEPTANCE_CRITERION }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "job_id", nullable = false, updatable = false)
    private Job job;

    @Enumerated(EnumType.STRING)
    @Column(name = "item_type", nullable = false, length = 30, updatable = false)
    private Type itemType;

    @Column(name = "sequence_no", nullable = false, updatable = false)
    private int sequenceNo;

    @Column(name = "text", nullable = false, length = 2000, updatable = false)
    private String text;

    protected JobEngagementItem() {
    }

    public JobEngagementItem(Job job, Type itemType, int sequenceNo, String text) {
        this.job = job;
        this.itemType = itemType;
        this.sequenceNo = sequenceNo;
        this.text = text;
    }

    public Long getId() {
        return id;
    }

    public Type getItemType() {
        return itemType;
    }

    public int getSequenceNo() {
        return sequenceNo;
    }

    public String getText() {
        return text;
    }
}
