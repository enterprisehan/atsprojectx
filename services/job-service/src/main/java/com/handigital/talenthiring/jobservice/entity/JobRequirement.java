package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;

@Entity
@Table(
        name = "job_requirements",
        indexes = {
                @Index(name = "ix_job_requirements_job_id", columnList = "job_id")
        }
)
public class JobRequirement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "job_id", nullable = false, updatable = false)
    private Job job;

    @Enumerated(EnumType.STRING)
    @Column(name = "requirement_type", nullable = false, length = 20, updatable = false)
    private RequirementType requirementType;

    @Column(name = "skill_name", nullable = false, length = 100, updatable = false)
    private String skillName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected JobRequirement() {
    }

    public JobRequirement(Job job, RequirementType requirementType, String skillName) {
        this.job = job;
        this.requirementType = requirementType;
        this.skillName = skillName;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = OffsetDateTime.now();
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

    public RequirementType getRequirementType() {
        return requirementType;
    }

    public String getSkillName() {
        return skillName;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
