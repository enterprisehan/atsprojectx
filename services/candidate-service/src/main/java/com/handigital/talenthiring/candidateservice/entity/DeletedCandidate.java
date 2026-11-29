package com.handigital.talenthiring.candidateservice.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "deletedcandidate")
public class DeletedCandidate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "tenant_id", nullable = false, length = 100)
    private String tenantId;

    @Column(name = "username", nullable = false, length = 50)
    private String username;

    @Column(name = "candidate_name", nullable = false, length = 100)
    private String candidateName;

    @Column(name = "candidate_email", nullable = false, length = 100)
    private String candidateEmail;

    @Column(name = "client", nullable = false, length = 100)
    private String client;

    @Column(name = "profile", nullable = false, length = 100)
    private String profile;

    @Column(name = "status", nullable = false, length = 100)
    private String status;

    public DeletedCandidate() {
    }

    public DeletedCandidate(
            String tenantId,
            String username,
            String candidateName,
            String candidateEmail,
            String client,
            String profile,
            String status
    ) {
        this.tenantId = tenantId;
        this.username = username;
        this.candidateName = candidateName;
        this.candidateEmail = candidateEmail;
        this.client = client;
        this.profile = profile;
        this.status = status;
    }

    public Integer getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getUsername() {
        return username;
    }

    public String getCandidateName() {
        return candidateName;
    }

    public String getCandidateEmail() {
        return candidateEmail;
    }

    public String getClient() {
        return client;
    }

    public String getProfile() {
        return profile;
    }

    public String getStatus() {
        return status;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public void setCandidateName(String candidateName) {
        this.candidateName = candidateName;
    }

    public void setCandidateEmail(String candidateEmail) {
        this.candidateEmail = candidateEmail;
    }

    public void setClient(String client) {
        this.client = client;
    }

    public void setProfile(String profile) {
        this.profile = profile;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}