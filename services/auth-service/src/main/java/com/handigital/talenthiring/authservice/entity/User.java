package com.handigital.talenthiring.authservice.entity;

import jakarta.persistence.*;
import java.time.OffsetDateTime;

@Entity
@Table(
        name = "users",
        indexes = {
                @Index(name = "ix_users_email", columnList = "email"),
                @Index(name = "ix_users_user_type_is_active", columnList = "user_type,is_active"),
                @Index(name = "ix_users_tenant_id", columnList = "tenant_id"),
                @Index(name = "ix_users_tenant_username", columnList = "tenant_id,username")
        }
)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "username", nullable = false, unique = true, length = 50)
    private String username;

    @Column(name = "password", nullable = false, length = 300)
    private String password;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "email", nullable = false, length = 100)
    private String email;

    @Column(name = "user_type", nullable = false, length = 20)
    private String userType;

    @Column(name = "client", length = 100)
    private String client;

    @Column(name = "department", length = 100)
    private String department;

    @Column(name = "is_active")
    private Boolean active = true;

    @Column(name = "is_verified")
    private Boolean verified = false;

    @Column(name = "created_by", length = 50)
    private String createdBy;

    @Column(name = "otp", length = 6)
    private String otp;

    @Column(name = "otp_created_at")
    private OffsetDateTime otpCreatedAt;

    @Column(name = "otp_attempts", nullable = false)
    private Integer otpAttempts = 0;

    @Column(name = "registration_completed", length = 50)
    private String registrationCompleted;

    @Column(name = "filename", length = 100)
    private String filename;

    @Column(name = "image_file")
    private byte[] imageFile;

    @Column(name = "image_deleted")
    private Boolean imageDeleted = false;

    // Scalar reference to candidate-service's candidate id; CANDIDATE accounts only (V7).
    @Column(name = "candidate_id")
    private Integer candidateId;

    public Integer getCandidateId() {
        return candidateId;
    }

    public void setCandidateId(Integer candidateId) {
        this.candidateId = candidateId;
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

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getUserType() {
        return userType;
    }

    public void setUserType(String userType) {
        this.userType = userType;
    }

    public String getClient() {
        return client;
    }

    public void setClient(String client) {
        this.client = client;
    }

    public String getDepartment() {
        return department;
    }

    public void setDepartment(String department) {
        this.department = department;
    }

    public Boolean getActive() {
        return active;
    }

    public void setActive(Boolean active) {
        this.active = active;
    }

    public Boolean getVerified() {
        return verified;
    }

    public void setVerified(Boolean verified) {
        this.verified = verified;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public String getOtp() {
        return otp;
    }

    public void setOtp(String otp) {
        this.otp = otp;
    }

    public OffsetDateTime getOtpCreatedAt() {
        return otpCreatedAt;
    }

    public void setOtpCreatedAt(OffsetDateTime otpCreatedAt) {
        this.otpCreatedAt = otpCreatedAt;
    }

    public Integer getOtpAttempts() {
        return otpAttempts;
    }

    public void setOtpAttempts(Integer otpAttempts) {
        this.otpAttempts = otpAttempts;
    }

    public String getRegistrationCompleted() {
        return registrationCompleted;
    }

    public void setRegistrationCompleted(String registrationCompleted) {
        this.registrationCompleted = registrationCompleted;
    }

    public String getFilename() {
        return filename;
    }

    public void setFilename(String filename) {
        this.filename = filename;
    }

    public byte[] getImageFile() {
        return imageFile;
    }

    public void setImageFile(byte[] imageFile) {
        this.imageFile = imageFile;
    }

    public Boolean getImageDeleted() {
        return imageDeleted;
    }

    public void setImageDeleted(Boolean imageDeleted) {
        this.imageDeleted = imageDeleted;
    }
}