package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(
        name = "jobs",
        indexes = {
                @Index(name = "ix_jobs_tenant_id", columnList = "tenant_id"),
                @Index(name = "ix_jobs_tenant_status", columnList = "tenant_id,status"),
                @Index(name = "ix_jobs_tenant_employment_type", columnList = "tenant_id,employment_type"),
                @Index(name = "ix_jobs_tenant_work_mode", columnList = "tenant_id,work_mode"),
                @Index(name = "ix_jobs_hiring_manager_user_id", columnList = "hiring_manager_user_id")
        }
)
public class Job {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "description", nullable = false, columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private JobStatus status = JobStatus.ACTIVE;

    @Enumerated(EnumType.STRING)
    @Column(name = "employment_type", nullable = false, length = 20)
    private EmploymentType employmentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "work_mode", nullable = false, length = 20)
    private WorkMode workMode;

    @Column(name = "location", length = 150)
    private String location;

    @Column(name = "department", length = 100)
    private String department;

    @Column(name = "client", length = 200)
    private String client;

    @Column(name = "min_experience_years")
    private Short minExperienceYears;

    @Column(name = "max_experience_years")
    private Short maxExperienceYears;

    @Column(name = "min_salary", precision = 12, scale = 2)
    private BigDecimal minSalary;

    @Column(name = "max_salary", precision = 12, scale = 2)
    private BigDecimal maxSalary;

    @Column(name = "currency", length = 3)
    private String currency;

    @Column(name = "shift_timings", length = 100)
    private String shiftTimings;

    @Column(name = "notice_period", length = 100)
    private String noticePeriod;

    @Column(name = "contract_duration_months")
    private Integer contractDurationMonths;

    @Column(name = "job_duration", length = 100)
    private String jobDuration;

    @Column(name = "number_of_positions", nullable = false)
    private Integer numberOfPositions;

    // Optional: may be assigned after the requisition is created (V12).
    @Column(name = "hiring_manager_user_id")
    private Integer hiringManagerUserId;

    @Column(name = "responsibilities", columnDefinition = "TEXT")
    private String responsibilities;

    @Column(name = "must_have", columnDefinition = "TEXT")
    private String mustHave;

    @Column(name = "nice_to_have", columnDefinition = "TEXT")
    private String niceToHave;

    @Column(name = "approval_notes", columnDefinition = "TEXT")
    private String approvalNotes;

    // Scalar reference to a JD document owned by a document-storage service
    // (matches application-service's Application.resumeDocumentId pattern) —
    // job-service does not itself store JD PDF/document binaries. No FK: the
    // referenced document may live in another service's database.
    @Column(name = "jd_document_id")
    private UUID jdDocumentId;

    @Column(name = "application_questions", columnDefinition = "jsonb")
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    private Map<String, Object> applicationQuestions;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private Integer createdByUserId;

    @Column(name = "updated_by_user_id")
    private Integer updatedByUserId;

    // When the job became ACTIVE: its creation time, since a job is ACTIVE as
    // soon as it is created (V15 backfills existing rows from created_at).
    // Internal only: says nothing about publication on LinkedIn or the HAN
    // Careers page. The old published_at survives, unmapped, as
    // legacy_published_at.
    @Column(name = "activated_at")
    private OffsetDateTime activatedAt;

    @Column(name = "closed_at")
    private OffsetDateTime closedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @OneToMany(mappedBy = "job", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<JobRequirement> requirements = new ArrayList<>();

    @OneToMany(mappedBy = "job", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    private List<JobInterviewRoundConfiguration> interviewRounds = new ArrayList<>();

    // ---- Freelancer engagement (V19). Null / empty for every other employment type
    // (ck_jobs_engagement_freelancer_only and the child-table triggers enforce it).

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pricing_model_option_id")
    private JobOption pricingModel;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_basis_option_id")
    private JobOption paymentBasis;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "engagement_type_option_id")
    private JobOption engagementType;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "job_availability_selections",
            joinColumns = @JoinColumn(name = "job_id"),
            inverseJoinColumns = @JoinColumn(name = "option_id"))
    private java.util.Set<JobOption> availability = new java.util.LinkedHashSet<>();

    /** The pricing model's budget unit when the job was saved: what min/max_salary are quoted in. */
    @Column(name = "budget_unit", length = 20)
    private String budgetUnit;

    @Column(name = "expected_hours_per_week")
    private Short expectedHoursPerWeek;

    @Column(name = "project_overview", columnDefinition = "TEXT")
    private String projectOverview;

    @Column(name = "project_scope", columnDefinition = "TEXT")
    private String projectScope;

    @Column(name = "expected_start_date")
    private java.time.LocalDate expectedStartDate;

    @Column(name = "expected_end_date")
    private java.time.LocalDate expectedEndDate;

    @Column(name = "engagement_ongoing")
    private Boolean engagementOngoing;

    @Column(name = "timezone_overlap", length = 200)
    private String timezoneOverlap;

    @Column(name = "availability_notes", length = 500)
    private String availabilityNotes;

    @OneToMany(mappedBy = "job", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("itemType ASC, sequenceNo ASC")
    private List<JobEngagementItem> engagementItems = new ArrayList<>();

    @OneToMany(mappedBy = "job", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("sequenceNo ASC")
    private List<JobMilestone> milestones = new ArrayList<>();

    protected Job() {
    }

    public Job(String tenantId, String title, String description, EmploymentType employmentType,
               WorkMode workMode, Integer numberOfPositions, Integer hiringManagerUserId, Integer createdByUserId) {
        this.tenantId = tenantId;
        this.title = title;
        this.description = description;
        this.status = JobStatus.ACTIVE;
        this.employmentType = employmentType;
        this.workMode = workMode;
        this.numberOfPositions = numberOfPositions;
        this.hiringManagerUserId = hiringManagerUserId;
        this.createdByUserId = createdByUserId;
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.status == JobStatus.ACTIVE && this.activatedAt == null) {
            this.activatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public JobStatus getStatus() {
        return status;
    }

    public void setStatus(JobStatus status) {
        this.status = status;
    }

    public EmploymentType getEmploymentType() {
        return employmentType;
    }

    public void setEmploymentType(EmploymentType employmentType) {
        this.employmentType = employmentType;
    }

    public WorkMode getWorkMode() {
        return workMode;
    }

    public void setWorkMode(WorkMode workMode) {
        this.workMode = workMode;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getDepartment() {
        return department;
    }

    public void setDepartment(String department) {
        this.department = department;
    }

    public String getClient() {
        return client;
    }

    public void setClient(String client) {
        this.client = client;
    }

    public Short getMinExperienceYears() {
        return minExperienceYears;
    }

    public void setMinExperienceYears(Short minExperienceYears) {
        this.minExperienceYears = minExperienceYears;
    }

    public Short getMaxExperienceYears() {
        return maxExperienceYears;
    }

    public void setMaxExperienceYears(Short maxExperienceYears) {
        this.maxExperienceYears = maxExperienceYears;
    }

    public BigDecimal getMinSalary() {
        return minSalary;
    }

    public void setMinSalary(BigDecimal minSalary) {
        this.minSalary = minSalary;
    }

    public BigDecimal getMaxSalary() {
        return maxSalary;
    }

    public void setMaxSalary(BigDecimal maxSalary) {
        this.maxSalary = maxSalary;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getShiftTimings() {
        return shiftTimings;
    }

    public void setShiftTimings(String shiftTimings) {
        this.shiftTimings = shiftTimings;
    }

    public String getNoticePeriod() {
        return noticePeriod;
    }

    public void setNoticePeriod(String noticePeriod) {
        this.noticePeriod = noticePeriod;
    }

    public Integer getContractDurationMonths() {
        return contractDurationMonths;
    }

    public void setContractDurationMonths(Integer contractDurationMonths) {
        this.contractDurationMonths = contractDurationMonths;
    }

    public String getJobDuration() {
        return jobDuration;
    }

    public void setJobDuration(String jobDuration) {
        this.jobDuration = jobDuration;
    }

    public Integer getNumberOfPositions() {
        return numberOfPositions;
    }

    public void setNumberOfPositions(Integer numberOfPositions) {
        this.numberOfPositions = numberOfPositions;
    }

    public Integer getHiringManagerUserId() {
        return hiringManagerUserId;
    }

    public void setHiringManagerUserId(Integer hiringManagerUserId) {
        this.hiringManagerUserId = hiringManagerUserId;
    }

    public String getResponsibilities() {
        return responsibilities;
    }

    public void setResponsibilities(String responsibilities) {
        this.responsibilities = responsibilities;
    }

    public String getMustHave() {
        return mustHave;
    }

    public void setMustHave(String mustHave) {
        this.mustHave = mustHave;
    }

    public String getNiceToHave() {
        return niceToHave;
    }

    public void setNiceToHave(String niceToHave) {
        this.niceToHave = niceToHave;
    }

    public String getApprovalNotes() {
        return approvalNotes;
    }

    public void setApprovalNotes(String approvalNotes) {
        this.approvalNotes = approvalNotes;
    }

    public UUID getJdDocumentId() {
        return jdDocumentId;
    }

    public void setJdDocumentId(UUID jdDocumentId) {
        this.jdDocumentId = jdDocumentId;
    }

    public Map<String, Object> getApplicationQuestions() {
        return applicationQuestions;
    }

    public void setApplicationQuestions(Map<String, Object> applicationQuestions) {
        this.applicationQuestions = applicationQuestions;
    }

    public Integer getCreatedByUserId() {
        return createdByUserId;
    }

    public Integer getUpdatedByUserId() {
        return updatedByUserId;
    }

    public void setUpdatedByUserId(Integer updatedByUserId) {
        this.updatedByUserId = updatedByUserId;
    }

    public OffsetDateTime getActivatedAt() {
        return activatedAt;
    }

    public void setActivatedAt(OffsetDateTime activatedAt) {
        this.activatedAt = activatedAt;
    }

    public OffsetDateTime getClosedAt() {
        return closedAt;
    }

    public void setClosedAt(OffsetDateTime closedAt) {
        this.closedAt = closedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public List<JobRequirement> getRequirements() {
        return List.copyOf(requirements);
    }

    public void clearRequirements() {
        requirements.clear();
    }

    public void addRequirement(RequirementType requirementType, String skillName) {
        requirements.add(new JobRequirement(this, requirementType, skillName));
    }

    public List<JobInterviewRoundConfiguration> getInterviewRounds() {
        return List.copyOf(interviewRounds);
    }

    public void clearInterviewRounds() {
        interviewRounds.clear();
    }

    public void addInterviewRound(String roundName, int sequenceOrder) {
        interviewRounds.add(new JobInterviewRoundConfiguration(this, roundName, sequenceOrder));
    }

    // ---- Freelancer engagement (V19)

    /** Sets the scalar engagement fields together; the caller has validated them as one set. */
    public void applyEngagement(JobOption pricingModel, JobOption paymentBasis, JobOption engagementType,
                                String budgetUnit, Short expectedHoursPerWeek, String projectOverview,
                                String projectScope, java.time.LocalDate expectedStartDate,
                                java.time.LocalDate expectedEndDate, Boolean engagementOngoing,
                                String timezoneOverlap, String availabilityNotes) {
        this.pricingModel = pricingModel;
        this.paymentBasis = paymentBasis;
        this.engagementType = engagementType;
        this.budgetUnit = budgetUnit;
        this.expectedHoursPerWeek = expectedHoursPerWeek;
        this.projectOverview = projectOverview;
        this.projectScope = projectScope;
        this.expectedStartDate = expectedStartDate;
        this.expectedEndDate = expectedEndDate;
        this.engagementOngoing = engagementOngoing;
        this.timezoneOverlap = timezoneOverlap;
        this.availabilityNotes = availabilityNotes;
    }

    /** Removes every engagement detail (the job is not, or is no longer, a FREELANCER job). */
    public void clearEngagement() {
        applyEngagement(null, null, null, null, null, null, null, null, null, null, null, null);
        availability.clear();
        engagementItems.clear();
        milestones.clear();
    }

    public void clearEngagementChildren() {
        availability.clear();
        engagementItems.clear();
        milestones.clear();
    }

    public void addAvailability(JobOption option) {
        availability.add(option);
    }

    public void addEngagementItem(JobEngagementItem.Type type, int sequenceNo, String text) {
        engagementItems.add(new JobEngagementItem(this, type, sequenceNo, text));
    }

    public void addMilestone(int sequenceNo, String description, java.time.LocalDate targetDate,
                             BigDecimal amount, BigDecimal percentage, String paymentConditions) {
        milestones.add(new JobMilestone(this, sequenceNo, description, targetDate, amount, percentage,
                paymentConditions));
    }

    public boolean hasEngagement() {
        return pricingModel != null;
    }

    public JobOption getPricingModel() {
        return pricingModel;
    }

    public JobOption getPaymentBasis() {
        return paymentBasis;
    }

    public JobOption getEngagementType() {
        return engagementType;
    }

    public List<JobOption> getAvailability() {
        return availability.stream()
                .sorted(java.util.Comparator.comparingInt(JobOption::getSortOrder).thenComparing(JobOption::getCode))
                .toList();
    }

    public String getBudgetUnit() {
        return budgetUnit;
    }

    public Short getExpectedHoursPerWeek() {
        return expectedHoursPerWeek;
    }

    public String getProjectOverview() {
        return projectOverview;
    }

    public String getProjectScope() {
        return projectScope;
    }

    public java.time.LocalDate getExpectedStartDate() {
        return expectedStartDate;
    }

    public java.time.LocalDate getExpectedEndDate() {
        return expectedEndDate;
    }

    public Boolean getEngagementOngoing() {
        return engagementOngoing;
    }

    public String getTimezoneOverlap() {
        return timezoneOverlap;
    }

    public String getAvailabilityNotes() {
        return availabilityNotes;
    }

    public List<String> engagementItemTexts(JobEngagementItem.Type type) {
        return engagementItems.stream()
                .filter(item -> item.getItemType() == type)
                .sorted(java.util.Comparator.comparingInt(JobEngagementItem::getSequenceNo))
                .map(JobEngagementItem::getText)
                .toList();
    }

    public List<JobMilestone> getMilestones() {
        return milestones.stream()
                .sorted(java.util.Comparator.comparingInt(JobMilestone::getSequenceNo))
                .toList();
    }
}
