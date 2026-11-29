package com.handigital.talenthiring.candidateservice.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.handigital.talenthiring.candidateservice.entity.Candidate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

public class CandidateResponse {

    private Integer id;

    private String name;
    private String mobile;
    private String email;
    private String client;

    private String currentCompany;
    private String position;
    private String profile;
    private String currentJobLocation;
    private String preferredJobLocation;

    private String skills;
    private String qualifications;
    private String experience;
    private String relevantExperience;

    private String currentCtc;
    private String expectedCtc;
    private String noticePeriod;
    private LocalDate lastWorkingDate;

    private Boolean buyout;
    private String holdingOffer;
    private Integer total;
    private Double packageInLpa;

    private String recruiter;
    private String management;

    private String reasonForJobChange;
    private String remarks;
    private String comments;

    @JsonProperty("linkedin")
    private String linkedinUrl;

    private Integer userId;

    private String servingNoticePeriod;
    private String periodOfNotice;

    private String reference;
    private String referenceName;
    private String referencePosition;
    private String referenceInformation;

    private LocalDate dataUpdatedDate;
    private LocalTime dataUpdatedTime;

    private Boolean resumePresent;

    private String firstName;
    private String lastName;
    private String address;
    private String country;
    private String state;
    private String city;
    private String workAuthorization;

    private LocalDateTime termsAcceptedAt;

    private String tenantId;

    public static CandidateResponse from(Candidate candidate) {
        CandidateResponse response = new CandidateResponse();

        response.id = candidate.getId();
        response.name = candidate.getName();
        response.mobile = candidate.getMobile();
        response.email = candidate.getEmail();
        response.client = candidate.getClient();
        response.currentCompany = candidate.getCurrentCompany();
        response.position = candidate.getPosition();
        response.profile = candidate.getProfile();
        response.currentJobLocation = candidate.getCurrentJobLocation();
        response.preferredJobLocation = candidate.getPreferredJobLocation();
        response.skills = candidate.getSkills();
        response.qualifications = candidate.getQualifications();
        response.experience = candidate.getExperience();
        response.relevantExperience = candidate.getRelevantExperience();
        response.currentCtc = candidate.getCurrentCtc();
        response.expectedCtc = candidate.getExpectedCtc();
        response.noticePeriod = candidate.getNoticePeriod();
        response.lastWorkingDate = candidate.getLastWorkingDate();
        response.buyout = candidate.getBuyout();
        response.holdingOffer = candidate.getHoldingOffer();
        response.total = candidate.getTotal();
        response.packageInLpa = candidate.getPackageInLpa();
        response.recruiter = candidate.getRecruiter();
        response.management = candidate.getManagement();
        response.reasonForJobChange = candidate.getReasonForJobChange();
        response.remarks = candidate.getRemarks();
        response.comments = candidate.getComments();
        response.linkedinUrl = candidate.getLinkedinUrl();
        response.userId = candidate.getUserId();
        response.servingNoticePeriod = candidate.getServingNoticePeriod();
        response.periodOfNotice = candidate.getPeriodOfNotice();
        response.reference = candidate.getReference();
        response.referenceName = candidate.getReferenceName();
        response.referencePosition = candidate.getReferencePosition();
        response.referenceInformation = candidate.getReferenceInformation();
        response.dataUpdatedDate = candidate.getDataUpdatedDate();
        response.dataUpdatedTime = candidate.getDataUpdatedTime();
        response.resumePresent = candidate.getResumePresent();
        response.firstName = candidate.getFirstName();
        response.lastName = candidate.getLastName();
        response.address = candidate.getAddress();
        response.country = candidate.getCountry();
        response.state = candidate.getState();
        response.city = candidate.getCity();
        response.workAuthorization = candidate.getWorkAuthorization();
        response.termsAcceptedAt = candidate.getTermsAcceptedAt();
        response.tenantId = candidate.getTenantId();

        return response;
    }

    public Integer getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getMobile() {
        return mobile;
    }

    public String getEmail() {
        return email;
    }

    public String getClient() {
        return client;
    }

    public String getCurrentCompany() {
        return currentCompany;
    }

    public String getPosition() {
        return position;
    }

    public String getProfile() {
        return profile;
    }

    public String getCurrentJobLocation() {
        return currentJobLocation;
    }

    public String getPreferredJobLocation() {
        return preferredJobLocation;
    }

    public String getSkills() {
        return skills;
    }

    public String getQualifications() {
        return qualifications;
    }

    public String getExperience() {
        return experience;
    }

    public String getRelevantExperience() {
        return relevantExperience;
    }

    public String getCurrentCtc() {
        return currentCtc;
    }

    public String getExpectedCtc() {
        return expectedCtc;
    }

    public String getNoticePeriod() {
        return noticePeriod;
    }

    public LocalDate getLastWorkingDate() {
        return lastWorkingDate;
    }

    public Boolean getBuyout() {
        return buyout;
    }

    public String getHoldingOffer() {
        return holdingOffer;
    }

    public Integer getTotal() {
        return total;
    }

    public Double getPackageInLpa() {
        return packageInLpa;
    }

    public String getRecruiter() {
        return recruiter;
    }

    public String getManagement() {
        return management;
    }

    public String getReasonForJobChange() {
        return reasonForJobChange;
    }

    public String getRemarks() {
        return remarks;
    }

    public String getComments() {
        return comments;
    }

    public String getLinkedinUrl() {
        return linkedinUrl;
    }

    public Integer getUserId() {
        return userId;
    }

    public String getServingNoticePeriod() {
        return servingNoticePeriod;
    }

    public String getPeriodOfNotice() {
        return periodOfNotice;
    }

    public String getReference() {
        return reference;
    }

    public String getReferenceName() {
        return referenceName;
    }

    public String getReferencePosition() {
        return referencePosition;
    }

    public String getReferenceInformation() {
        return referenceInformation;
    }

    public LocalDate getDataUpdatedDate() {
        return dataUpdatedDate;
    }

    public LocalTime getDataUpdatedTime() {
        return dataUpdatedTime;
    }

    public Boolean getResumePresent() {
        return resumePresent;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public String getAddress() {
        return address;
    }

    public String getCountry() {
        return country;
    }

    public String getState() {
        return state;
    }

    public String getCity() {
        return city;
    }

    public String getWorkAuthorization() {
        return workAuthorization;
    }

    public LocalDateTime getTermsAcceptedAt() {
        return termsAcceptedAt;
    }

    public String getTenantId() {
        return tenantId;
    }
}