package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

@Entity
@Table(
        name = "job_interview_round_configurations",
        indexes = {
                @Index(name = "ix_job_interview_rounds_job_id", columnList = "job_id")
        }
)
public class JobInterviewRoundConfiguration {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "job_id", nullable = false, updatable = false)
    private Job job;

    @Column(name = "round_name", nullable = false, length = 100, updatable = false)
    private String roundName;

    @Column(name = "sequence_order", nullable = false, updatable = false)
    private Integer sequenceOrder;

    protected JobInterviewRoundConfiguration() {
    }

    public JobInterviewRoundConfiguration(Job job, String roundName, Integer sequenceOrder) {
        this.job = job;
        this.roundName = roundName;
        this.sequenceOrder = sequenceOrder;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Job getJob() {
        return job;
    }

    public String getRoundName() {
        return roundName;
    }

    public Integer getSequenceOrder() {
        return sequenceOrder;
    }
}
