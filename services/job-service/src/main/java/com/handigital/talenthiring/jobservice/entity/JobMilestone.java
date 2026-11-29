package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One user-defined milestone of a freelancer job (V19): an amount OR a percentage, never both. */
@Entity
@Table(name = "job_milestones")
public class JobMilestone {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "job_id", nullable = false, updatable = false)
    private Job job;

    @Column(name = "sequence_no", nullable = false, updatable = false)
    private int sequenceNo;

    @Column(name = "description", nullable = false, length = 1000, updatable = false)
    private String description;

    @Column(name = "target_date", updatable = false)
    private LocalDate targetDate;

    @Column(name = "amount", precision = 12, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(name = "percentage", precision = 5, scale = 2, updatable = false)
    private BigDecimal percentage;

    @Column(name = "payment_conditions", length = 1000, updatable = false)
    private String paymentConditions;

    protected JobMilestone() {
    }

    public JobMilestone(Job job, int sequenceNo, String description, LocalDate targetDate, BigDecimal amount,
                        BigDecimal percentage, String paymentConditions) {
        this.job = job;
        this.sequenceNo = sequenceNo;
        this.description = description;
        this.targetDate = targetDate;
        this.amount = amount;
        this.percentage = percentage;
        this.paymentConditions = paymentConditions;
    }

    public Long getId() {
        return id;
    }

    public int getSequenceNo() {
        return sequenceNo;
    }

    public String getDescription() {
        return description;
    }

    public LocalDate getTargetDate() {
        return targetDate;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getPercentage() {
        return percentage;
    }

    public String getPaymentConditions() {
        return paymentConditions;
    }
}
