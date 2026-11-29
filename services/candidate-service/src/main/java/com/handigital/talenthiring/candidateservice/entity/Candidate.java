package com.handigital.talenthiring.candidateservice.entity;

import jakarta.persistence.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

@Entity
@Table(
        name = "candidates",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_candidates_tenant_email",
                        columnNames = {"tenant_id", "email"}
                )
        }
)
public class Candidate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "mobile", nullable = false, length = 20)
    private String mobile;

    @Column(name = "email", nullable = false, length = 100)
    private String email;

    @Column(name = "client", nullable = false, length = 100)
    private String client;

    @Column(name = "current_company", length = 100)
    private String currentCompany;

    @Column(name = "position", length = 100)
    private String position;

    @Column(name = "profile", length = 200)
    private String profile;

    @Column(name = "current_job_location", length = 100)
    private String currentJobLocation;

    @Column(name = "preferred_job_location", length = 100)
    private String preferredJobLocation;

    @Lob
    @Basic(fetch = FetchType.LAZY)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARBINARY)
    @Column(name = "resume")
    private byte[] resume;

    @Column(name = "resume_document_id")
    private UUID resumeDocumentId;

    @Column(name = "skills", length = 500)
    private String skills;

    @Column(name = "qualifications", length = 200)
    private String qualifications;

    @Column(name = "experience", length = 200)
    private String experience;

    @Column(name = "relevant_experience", length = 200)
    private String relevantExperience;

    @Column(name = "current_ctc", length = 200)
    private String currentCtc;

    @Column(name = "expected_ctc", length = 200)
    private String expectedCtc;

    @Column(name = "notice_period", length = 20)
    private String noticePeriod;

    @Column(name = "last_working_date")
    private LocalDate lastWorkingDate;

    @Column(name = "buyout")
    private Boolean buyout = false;

    @Column(name = "holding_offer", length = 20)
    private String holdingOffer;

    @Column(name = "total")
    private Integer total;

    @Column(name = "package_in_lpa")
    private Double packageInLpa;

    @Column(name = "recruiter", length = 100)
    private String recruiter;

    @Column(name = "management", length = 100)
    private String management;

    @Column(name = "reason_for_job_change", length = 200)
    private String reasonForJobChange;

    @Column(name = "remarks", length = 200)
    private String remarks;

    @Column(name = "date_created")
    private LocalDate dateCreated;

    @Column(name = "time_created")
    private LocalTime timeCreated;

    @Column(name = "comments", length = 1000)
    private String comments;

    @Column(name = "linkedin_url", length = 1000)
    private String linkedinUrl;

    @Column(name = "user_id")
    private Integer userId;

    @Column(name = "serving_notice_period", length = 200)
    private String servingNoticePeriod;

    @Column(name = "period_of_notice", length = 1000)
    private String periodOfNotice;

    @Column(name = "reference", length = 200)
    private String reference;

    @Column(name = "reference_name", length = 200)
    private String referenceName;

    @Column(name = "reference_position", length = 200)
    private String referencePosition;

    @Column(name = "reference_information", length = 200)
    private String referenceInformation;

    @Column(name = "data_updated_date")
    private LocalDate dataUpdatedDate;

    @Column(name = "data_updated_time")
    private LocalTime dataUpdatedTime;

    @Column(name = "resume_present")
    private Boolean resumePresent = false;

    @Column(name = "first_name", length = 60)
    private String firstName;

    @Column(name = "last_name", length = 60)
    private String lastName;

    @Column(name = "address", length = 300)
    private String address;

    @Column(name = "country", length = 60)
    private String country;

    @Column(name = "state", length = 60)
    private String state;

    @Column(name = "city", length = 60)
    private String city;

    @Column(name = "work_authorization", length = 100)
    private String workAuthorization;

    @Column(name = "terms_accepted_at")
    private LocalDateTime termsAcceptedAt;

    public Candidate() {
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getMobile() {
        return mobile;
    }

    public void setMobile(String mobile) {
        this.mobile = mobile;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getClient() {
        return client;
    }

    public void setClient(String client) {
        this.client = client;
    }

    public String getCurrentCompany() {
        return currentCompany;
    }

    public void setCurrentCompany(String currentCompany) {
        this.currentCompany = currentCompany;
    }

    public String getPosition() {
        return position;
    }

    public void setPosition(String position) {
        this.position = position;
    }

    public String getProfile() {
        return profile;
    }

    public void setProfile(String profile) {
        this.profile = profile;
    }

    public String getCurrentJobLocation() {
        return currentJobLocation;
    }

    public void setCurrentJobLocation(String currentJobLocation) {
        this.currentJobLocation = currentJobLocation;
    }

    public String getPreferredJobLocation() {
        return preferredJobLocation;
    }

    public void setPreferredJobLocation(String preferredJobLocation) {
        this.preferredJobLocation = preferredJobLocation;
    }

    public byte[] getResume() {
        return resume;
    }

    public void setResume(byte[] resume) {
        this.resume = resume;
    }

    public UUID getResumeDocumentId() {
        return resumeDocumentId;
    }

    public void setResumeDocumentId(UUID resumeDocumentId) {
        this.resumeDocumentId = resumeDocumentId;
    }

    public String getSkills() {
        return skills;
    }

    public void setSkills(String skills) {
        this.skills = skills;
    }

    public String getQualifications() {
        return qualifications;
    }

    public void setQualifications(String qualifications) {
        this.qualifications = qualifications;
    }

    public String getExperience() {
        return experience;
    }

    public void setExperience(String experience) {
        this.experience = experience;
    }

    public String getRelevantExperience() {
        return relevantExperience;
    }

    public void setRelevantExperience(String relevantExperience) {
        this.relevantExperience = relevantExperience;
    }

    public String getCurrentCtc() {
        return currentCtc;
    }

    public void setCurrentCtc(String currentCtc) {
        this.currentCtc = currentCtc;
    }

    public String getExpectedCtc() {
        return expectedCtc;
    }

    public void setExpectedCtc(String expectedCtc) {
        this.expectedCtc = expectedCtc;
    }

    public String getNoticePeriod() {
        return noticePeriod;
    }

    public void setNoticePeriod(String noticePeriod) {
        this.noticePeriod = noticePeriod;
    }

    public LocalDate getLastWorkingDate() {
        return lastWorkingDate;
    }

    public void setLastWorkingDate(LocalDate lastWorkingDate) {
        this.lastWorkingDate = lastWorkingDate;
    }

    public Boolean getBuyout() {
        return buyout;
    }

    public void setBuyout(Boolean buyout) {
        this.buyout = buyout;
    }

    public String getHoldingOffer() {
        return holdingOffer;
    }

    public void setHoldingOffer(String holdingOffer) {
        this.holdingOffer = holdingOffer;
    }

    public Integer getTotal() {
        return total;
    }

    public void setTotal(Integer total) {
        this.total = total;
    }

    public Double getPackageInLpa() {
        return packageInLpa;
    }

    public void setPackageInLpa(Double packageInLpa) {
        this.packageInLpa = packageInLpa;
    }

    public String getRecruiter() {
        return recruiter;
    }

    public void setRecruiter(String recruiter) {
        this.recruiter = recruiter;
    }

    public String getManagement() {
        return management;
    }

    public void setManagement(String management) {
        this.management = management;
    }

    public String getReasonForJobChange() {
        return reasonForJobChange;
    }

    public void setReasonForJobChange(String reasonForJobChange) {
        this.reasonForJobChange = reasonForJobChange;
    }

    public String getRemarks() {
        return remarks;
    }

    public void setRemarks(String remarks) {
        this.remarks = remarks;
    }

    public LocalDate getDateCreated() {
        return dateCreated;
    }

    public void setDateCreated(LocalDate dateCreated) {
        this.dateCreated = dateCreated;
    }

    public LocalTime getTimeCreated() {
        return timeCreated;
    }

    public void setTimeCreated(LocalTime timeCreated) {
        this.timeCreated = timeCreated;
    }

    public String getComments() {
        return comments;
    }

    public void setComments(String comments) {
        this.comments = comments;
    }

    public String getLinkedinUrl() {
        return linkedinUrl;
    }

    public void setLinkedinUrl(String linkedinUrl) {
        this.linkedinUrl = linkedinUrl;
    }

    public Integer getUserId() {
        return userId;
    }

    public void setUserId(Integer userId) {
        this.userId = userId;
    }

    public String getServingNoticePeriod() {
        return servingNoticePeriod;
    }

    public void setServingNoticePeriod(String servingNoticePeriod) {
        this.servingNoticePeriod = servingNoticePeriod;
    }

    public String getPeriodOfNotice() {
        return periodOfNotice;
    }

    public void setPeriodOfNotice(String periodOfNotice) {
        this.periodOfNotice = periodOfNotice;
    }

    public String getReference() {
        return reference;
    }

    public void setReference(String reference) {
        this.reference = reference;
    }

    public String getReferenceName() {
        return referenceName;
    }

    public void setReferenceName(String referenceName) {
        this.referenceName = referenceName;
    }

    public String getReferencePosition() {
        return referencePosition;
    }

    public void setReferencePosition(String referencePosition) {
        this.referencePosition = referencePosition;
    }

    public String getReferenceInformation() {
        return referenceInformation;
    }

    public void setReferenceInformation(String referenceInformation) {
        this.referenceInformation = referenceInformation;
    }

    public LocalDate getDataUpdatedDate() {
        return dataUpdatedDate;
    }

    public void setDataUpdatedDate(LocalDate dataUpdatedDate) {
        this.dataUpdatedDate = dataUpdatedDate;
    }

    public LocalTime getDataUpdatedTime() {
        return dataUpdatedTime;
    }

    public void setDataUpdatedTime(LocalTime dataUpdatedTime) {
        this.dataUpdatedTime = dataUpdatedTime;
    }

    public Boolean getResumePresent() {
        return resumePresent;
    }

    public void setResumePresent(Boolean resumePresent) {
        this.resumePresent = resumePresent;
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    public String getCountry() {
        return country;
    }

    public void setCountry(String country) {
        this.country = country;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public String getWorkAuthorization() {
        return workAuthorization;
    }

    public void setWorkAuthorization(String workAuthorization) {
        this.workAuthorization = workAuthorization;
    }

    public LocalDateTime getTermsAcceptedAt() {
        return termsAcceptedAt;
    }

    public void setTermsAcceptedAt(LocalDateTime termsAcceptedAt) {
        this.termsAcceptedAt = termsAcceptedAt;
    }
}