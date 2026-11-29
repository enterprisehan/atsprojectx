package com.handigital.talenthiring.jobservice.dto;

import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.entity.WorkMode;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class JobResponse {

    private UUID id;
    private String tenantId;
    private String title;
    private String description;
    private JobStatus status;
    private EmploymentType employmentType;
    private WorkMode workMode;
    private String location;
    private String department;
    private String client;
    private Short minExperienceYears;
    private Short maxExperienceYears;
    private BigDecimal minSalary;
    private BigDecimal maxSalary;
    private String currency;
    private String shiftTimings;
    private String noticePeriod;
    private Integer contractDurationMonths;
    private String jobDuration;
    private Integer numberOfPositions;
    private Integer hiringManagerUserId;
    private String responsibilities;
    private String mustHave;
    private String niceToHave;
    private String approvalNotes;
    private UUID jdDocumentId;
    private Map<String, Object> applicationQuestions;
    private List<String> requiredSkills;
    private List<String> preferredSkills;
    private List<String> interviewRounds;

    /** V19: the freelancer engagement; null for every other employment type. */
    private com.handigital.talenthiring.jobservice.dto.engagement.EngagementResponse engagement;

    private List<JobRecruiterResponse> recruiters = List.of();
    private Integer createdByUserId;
    private Integer updatedByUserId;
    private OffsetDateTime activatedAt;
    private OffsetDateTime closedAt;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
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

    public List<String> getRequiredSkills() {
        return requiredSkills;
    }

    public void setRequiredSkills(List<String> requiredSkills) {
        this.requiredSkills = requiredSkills;
    }

    public List<String> getPreferredSkills() {
        return preferredSkills;
    }

    public void setPreferredSkills(List<String> preferredSkills) {
        this.preferredSkills = preferredSkills;
    }

    public List<String> getInterviewRounds() {
        return interviewRounds;
    }

    public void setInterviewRounds(List<String> interviewRounds) {
        this.interviewRounds = interviewRounds;
    }

    public Integer getCreatedByUserId() {
        return createdByUserId;
    }

    public void setCreatedByUserId(Integer createdByUserId) {
        this.createdByUserId = createdByUserId;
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

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public List<JobRecruiterResponse> getRecruiters() {
        return recruiters;
    }

    public void setRecruiters(List<JobRecruiterResponse> recruiters) {
        this.recruiters = recruiters != null ? recruiters : List.of();
    }

    public com.handigital.talenthiring.jobservice.dto.engagement.EngagementResponse getEngagement() {
        return engagement;
    }

    public void setEngagement(com.handigital.talenthiring.jobservice.dto.engagement.EngagementResponse engagement) {
        this.engagement = engagement;
    }
}
