package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
        name = "job_versions",
        indexes = {
                @Index(name = "ix_job_versions_tenant_job", columnList = "tenant_id,job_id"),
                @Index(name = "ix_job_versions_job_version", columnList = "job_id,version_number")
        }
)
public class JobVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "version_number", nullable = false, updatable = false)
    private Integer versionNumber;

    @Column(name = "title", nullable = false, length = 200, updatable = false)
    private String title;

    @Column(name = "description", nullable = false, columnDefinition = "TEXT", updatable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "employment_type", nullable = false, length = 20, updatable = false)
    private EmploymentType employmentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "work_mode", nullable = false, length = 20, updatable = false)
    private WorkMode workMode;

    @Column(name = "location", length = 150, updatable = false)
    private String location;

    @Column(name = "min_experience_years", updatable = false)
    private Short minExperienceYears;

    @Column(name = "max_experience_years", updatable = false)
    private Short maxExperienceYears;

    @Column(name = "min_salary", precision = 12, scale = 2, updatable = false)
    private BigDecimal minSalary;

    @Column(name = "max_salary", precision = 12, scale = 2, updatable = false)
    private BigDecimal maxSalary;

    @Column(name = "currency", length = 3, updatable = false)
    private String currency;

    @Column(name = "number_of_positions", nullable = false, updatable = false)
    private Integer numberOfPositions;

    @Column(name = "department", length = 100, updatable = false)
    private String department;

    @Column(name = "client", length = 200, updatable = false)
    private String client;

    @Column(name = "shift_timings", length = 100, updatable = false)
    private String shiftTimings;

    @Column(name = "notice_period", length = 100, updatable = false)
    private String noticePeriod;

    @Column(name = "contract_duration_months", updatable = false)
    private Integer contractDurationMonths;

    @Column(name = "job_duration", length = 100, updatable = false)
    private String jobDuration;

    @Column(name = "responsibilities", columnDefinition = "TEXT", updatable = false)
    private String responsibilities;

    @Column(name = "must_have", columnDefinition = "TEXT", updatable = false)
    private String mustHave;

    @Column(name = "nice_to_have", columnDefinition = "TEXT", updatable = false)
    private String niceToHave;

    @Column(name = "required_skills", columnDefinition = "TEXT", updatable = false)
    private String requiredSkills;

    @Column(name = "preferred_skills", columnDefinition = "TEXT", updatable = false)
    private String preferredSkills;

    @Column(name = "change_reason", length = 500, updatable = false)
    private String changeReason;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private Integer createdByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    /**
     * V19: the freelancer engagement as saved, with option codes AND their labels
     * at that moment, so history survives later renames or deactivations.
     */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(name = "engagement_snapshot", columnDefinition = "jsonb", updatable = false)
    private java.util.Map<String, Object> engagementSnapshot;

    protected JobVersion() {
    }

    public java.util.Map<String, Object> getEngagementSnapshot() {
        return engagementSnapshot;
    }

    public void setEngagementSnapshot(java.util.Map<String, Object> engagementSnapshot) {
        this.engagementSnapshot = engagementSnapshot;
    }

    public JobVersion(String tenantId, UUID jobId, Integer versionNumber, String title, String description,
                       EmploymentType employmentType, WorkMode workMode, String location,
                       Short minExperienceYears, Short maxExperienceYears, BigDecimal minSalary, BigDecimal maxSalary,
                       String currency, Integer numberOfPositions, String department, String client,
                       String shiftTimings,
                       String noticePeriod, Integer contractDurationMonths, String jobDuration,
                       String responsibilities, String mustHave, String niceToHave, String requiredSkills,
                       String preferredSkills, String changeReason, Integer createdByUserId) {
        this.tenantId = tenantId;
        this.jobId = jobId;
        this.versionNumber = versionNumber;
        this.title = title;
        this.description = description;
        this.employmentType = employmentType;
        this.workMode = workMode;
        this.location = location;
        this.minExperienceYears = minExperienceYears;
        this.maxExperienceYears = maxExperienceYears;
        this.minSalary = minSalary;
        this.maxSalary = maxSalary;
        this.currency = currency;
        this.numberOfPositions = numberOfPositions;
        this.department = department;
        this.client = client;
        this.shiftTimings = shiftTimings;
        this.noticePeriod = noticePeriod;
        this.contractDurationMonths = contractDurationMonths;
        this.jobDuration = jobDuration;
        this.responsibilities = responsibilities;
        this.mustHave = mustHave;
        this.niceToHave = niceToHave;
        this.requiredSkills = requiredSkills;
        this.preferredSkills = preferredSkills;
        this.changeReason = changeReason;
        this.createdByUserId = createdByUserId;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = OffsetDateTime.now();
    }

    public Long getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public Integer getVersionNumber() {
        return versionNumber;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public EmploymentType getEmploymentType() {
        return employmentType;
    }

    public WorkMode getWorkMode() {
        return workMode;
    }

    public String getLocation() {
        return location;
    }

    public Short getMinExperienceYears() {
        return minExperienceYears;
    }

    public Short getMaxExperienceYears() {
        return maxExperienceYears;
    }

    public BigDecimal getMinSalary() {
        return minSalary;
    }

    public BigDecimal getMaxSalary() {
        return maxSalary;
    }

    public String getCurrency() {
        return currency;
    }

    public Integer getNumberOfPositions() {
        return numberOfPositions;
    }

    public String getDepartment() {
        return department;
    }

    public String getClient() {
        return client;
    }

    public String getShiftTimings() {
        return shiftTimings;
    }

    public String getNoticePeriod() {
        return noticePeriod;
    }

    public Integer getContractDurationMonths() {
        return contractDurationMonths;
    }

    public String getJobDuration() {
        return jobDuration;
    }

    public String getResponsibilities() {
        return responsibilities;
    }

    public String getMustHave() {
        return mustHave;
    }

    public String getNiceToHave() {
        return niceToHave;
    }

    public String getRequiredSkills() {
        return requiredSkills;
    }

    public String getPreferredSkills() {
        return preferredSkills;
    }

    public String getChangeReason() {
        return changeReason;
    }

    public Integer getCreatedByUserId() {
        return createdByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
