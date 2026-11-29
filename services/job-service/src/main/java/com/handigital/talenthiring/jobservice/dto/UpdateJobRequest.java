package com.handigital.talenthiring.jobservice.dto;

import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class UpdateJobRequest {

    @NotBlank
    @Size(max = 200)
    private String title;

    @NotBlank
    private String description;

    @NotNull
    private EmploymentType employmentType;

    @NotNull
    private WorkMode workMode;

    @Size(max = 150)
    private String location;

    @Size(max = 100)
    private String department;

    /**
     * Unlike the other fields on this DTO, {@code client} is NOT full-replace:
     * a null/omitted value leaves the job's existing client unchanged instead
     * of clearing it (mirrors Python's {@code JobEdit.client: Optional[str] =
     * None} partial-update semantics).
     */
    @Size(max = 200)
    private String client;

    @Min(0)
    private Short minExperienceYears;

    @Min(0)
    private Short maxExperienceYears;

    @DecimalMin("0.0")
    private BigDecimal minSalary;

    @DecimalMin("0.0")
    private BigDecimal maxSalary;

    @Pattern(regexp = "[A-Z]{3}")
    private String currency;

    @Size(max = 100)
    private String shiftTimings;

    @Size(max = 100)
    private String noticePeriod;

    @Min(1)
    private Integer contractDurationMonths;

    @Size(max = 100)
    private String jobDuration;

    @NotNull
    @Min(1)
    private Integer numberOfPositions;

    // Optional: hiring manager can be null/omitted or updated.
    private Integer hiringManagerUserId;

    // Optional: list of assigned recruiter user IDs (replacement set)
    private List<Integer> recruiterUserIds;

    private String responsibilities;

    private String mustHave;

    private String niceToHave;

    private Map<String, Object> applicationQuestions;

    /**
     * Reference to an already-uploaded JD document owned by a document-storage
     * service (job-service does not store the binary itself). Optional; null
     * clears any previously attached document reference (this DTO uses full-
     * replace PUT semantics like every other field here). Ignored if
     * {@link #jdDocument} is also supplied.
     */
    private UUID jdDocumentId;

    /**
     * Raw Base64-encoded JD file (PDF/DOCX/etc.), mirroring the existing
     * frontend/Python contract's {@code jd_pdf} field. When present, the
     * service decodes and uploads it to Document Service itself, replacing
     * any previous JD document only after the new one is safely stored.
     */
    private String jdDocument;

    private List<@NotBlank @Size(max = 100) String> requiredSkills = List.of();

    private List<@NotBlank @Size(max = 100) String> preferredSkills = List.of();

    private List<@NotBlank @Size(max = 100) String> interviewRounds = List.of();

    /**
     * V19: freelancer engagement details. Only for a FREELANCER job (400
     * otherwise); options are referenced by their codes.
     */
    @jakarta.validation.Valid
    private com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest engagement;


    @Size(max = 500)
    private String changeReason;

    @AssertTrue(message = "location is required unless workMode is REMOTE")
    private boolean isLocationValid() {
        return workMode == null || !workMode.isLocationRequired() || (location != null && !location.isBlank());
    }

    @AssertTrue(message = "maxExperienceYears must be greater than or equal to minExperienceYears")
    private boolean isExperienceRangeValid() {
        return minExperienceYears == null || maxExperienceYears == null || maxExperienceYears >= minExperienceYears;
    }

    @AssertTrue(message = "maxSalary must be greater than or equal to minSalary")
    private boolean isSalaryRangeValid() {
        return minSalary == null || maxSalary == null || maxSalary.compareTo(minSalary) >= 0;
    }

    @AssertTrue(message = "currency is required when minSalary or maxSalary is set")
    private boolean isCurrencyValid() {
        return (minSalary == null && maxSalary == null) || (currency != null && !currency.isBlank());
    }

    @AssertTrue(message = "contractDurationMonths is only applicable to CONTRACT or INTERNSHIP employment types")
    private boolean isContractDurationValid() {
        return contractDurationMonths == null || (employmentType != null && employmentType.isFixedTerm());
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

    public Map<String, Object> getApplicationQuestions() {
        return applicationQuestions;
    }

    public void setApplicationQuestions(Map<String, Object> applicationQuestions) {
        this.applicationQuestions = applicationQuestions;
    }

    public UUID getJdDocumentId() {
        return jdDocumentId;
    }

    public void setJdDocumentId(UUID jdDocumentId) {
        this.jdDocumentId = jdDocumentId;
    }

    public String getJdDocument() {
        return jdDocument;
    }

    public void setJdDocument(String jdDocument) {
        this.jdDocument = jdDocument;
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

    public String getChangeReason() {
        return changeReason;
    }

    public void setChangeReason(String changeReason) {
        this.changeReason = changeReason;
    }

    public List<Integer> getRecruiterUserIds() {
        return recruiterUserIds;
    }

    public void setRecruiterUserIds(List<Integer> recruiterUserIds) {
        this.recruiterUserIds = recruiterUserIds;
    }

    public com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest getEngagement() {
        return engagement;
    }

    public void setEngagement(com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest engagement) {
        this.engagement = engagement;
    }
}
