package com.handigital.talenthiring.candidateservice.dto.response;

import com.handigital.talenthiring.candidateservice.entity.Candidate;

import java.time.LocalDate;

public class CandidateSummaryResponse {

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

    private String recruiter;

    private Boolean resumePresent;
    private LocalDate dateCreated;

    public static CandidateSummaryResponse from(Candidate candidate) {

        CandidateSummaryResponse response =
                new CandidateSummaryResponse();

        response.id = candidate.getId();

        response.name = candidate.getName();
        response.mobile = candidate.getMobile();
        response.email = candidate.getEmail();
        response.client = candidate.getClient();

        response.currentCompany = candidate.getCurrentCompany();
        response.position = candidate.getPosition();
        response.profile = candidate.getProfile();

        response.currentJobLocation =
                candidate.getCurrentJobLocation();

        response.preferredJobLocation =
                candidate.getPreferredJobLocation();

        response.skills = candidate.getSkills();
        response.qualifications = candidate.getQualifications();
        response.experience = candidate.getExperience();
        response.relevantExperience =
                candidate.getRelevantExperience();

        response.recruiter = candidate.getRecruiter();

        response.resumePresent = candidate.getResumePresent();
        response.dateCreated = candidate.getDateCreated();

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

    public String getRecruiter() {
        return recruiter;
    }

    public Boolean getResumePresent() {
        return resumePresent;
    }

    public LocalDate getDateCreated() {
        return dateCreated;
    }
}