package com.handigital.talenthiring.candidateservice.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public class CandidateCreateRequest {

    @NotBlank
    @Size(max = 100)
    private String name;

    @NotBlank
    @Size(max = 20)
    private String mobile;

    @NotBlank
    @Email
    @Size(max = 100)
    private String email;

    @NotBlank
    @Size(max = 100)
    private String client;

    @Size(max = 100)
    private String currentCompany;

    @Size(max = 100)
    private String position;

    @Size(max = 200)
    private String profile;

    @Size(max = 100)
    private String currentJobLocation;

    @Size(max = 100)
    private String preferredJobLocation;

    @Size(max = 14_000_000)
    private String resume;

    @Size(max = 500)
    private String skills;

    @Size(max = 200)
    private String qualifications;

    @Size(max = 200)
    private String experience;

    @Size(max = 200)
    private String relevantExperience;

    @Size(max = 200)
    private String currentCtc;

    @Size(max = 200)
    private String expectedCtc;

    @Size(max = 20)
    private String noticePeriod;

    private LocalDate lastWorkingDate;

    private Boolean buyout = false;

    @Size(max = 20)
    private String holdingOffer;

    private String totalOffers;

    private String highestPackage;

    @Size(max = 100)
    private String recruiter;

    @Size(max = 100)
    private String management;

    @Size(max = 200)
    private String reasonForJobChange;

    @Size(max = 200)
    private String remarks;

    @Size(max = 1000)
    private String comments;

    @Size(max = 1000)
    @JsonProperty("linkedin")
    private String linkedinUrl;

    @Size(max = 200)
    private String reference;

    @Size(max = 200)
    private String referenceName;

    @Size(max = 200)
    private String referencePosition;

    @Size(max = 200)
    private String referenceInformation;

    @Size(max = 200)
    private String servingNoticePeriod;

    @Size(max = 1000)
    private String periodOfNotice;

    @Size(max = 60)
    private String firstName;

    @Size(max = 60)
    private String lastName;

    @Size(max = 300)
    private String address;

    @Size(max = 60)
    private String country;

    @Size(max = 60)
    private String state;

    @Size(max = 60)
    private String city;

    @Size(max = 100)
    private String workAuthorization;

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
        this.email = email != null ? email.trim() : null;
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

    public String getResume() {
        return resume;
    }

    public void setResume(String resume) {
        this.resume = resume;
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

    public String getTotalOffers() {
        return totalOffers;
    }

    public void setTotalOffers(String totalOffers) {
        this.totalOffers = totalOffers;
    }

    public String getHighestPackage() {
        return highestPackage;
    }

    public void setHighestPackage(String highestPackage) {
        this.highestPackage = highestPackage;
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
}