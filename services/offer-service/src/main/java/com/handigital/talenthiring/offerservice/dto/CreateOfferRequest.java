package com.handigital.talenthiring.offerservice.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Raise-an-offer request. tenantId, candidateId, jobId, candidateName,
 * jobTitle, creatorUserId, createdByName and status are never accepted here
 * (unknown JSON fields are ignored) — tenant and creator come from the JWT,
 * candidate and job from application-service, and the snapshots from
 * candidate- and job-service.
 */
public class CreateOfferRequest {

    @NotNull(message = "applicationId is required")
    private UUID applicationId;

    /** Annual CTC (or, for FREELANCER, the indicative engagement value). Never a float. */
    @NotNull(message = "salary is required")
    @DecimalMin(value = "0", inclusive = false, message = "salary must be greater than zero")
    @Digits(integer = 13, fraction = 2, message = "salary must have at most 13 digits and 2 decimal places")
    private BigDecimal salary;

    /** ISO 4217 alphabetic code, e.g. INR, USD, GBP, EUR. Stored as sent — never converted. */
    @NotBlank(message = "currency is required")
    @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code such as INR")
    private String currency;

    /**
     * FULL_TIME, PART_TIME, CONTRACT, INTERNSHIP, TEMPORARY or FREELANCER.
     * Anything but FREELANCER must match the job's employment type.
     */
    @NotBlank(message = "employmentType is required")
    private String employmentType;

    /** Must carry an explicit offset (e.g. 2026-10-20T18:30:00+05:30) and be in the future. */
    @NotNull(message = "expiresAt is required")
    @Future(message = "expiresAt must be in the future")
    private OffsetDateTime expiresAt;

    public UUID getApplicationId() {
        return applicationId;
    }

    public void setApplicationId(UUID applicationId) {
        this.applicationId = applicationId;
    }

    public BigDecimal getSalary() {
        return salary;
    }

    public void setSalary(BigDecimal salary) {
        this.salary = salary;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getEmploymentType() {
        return employmentType;
    }

    public void setEmploymentType(String employmentType) {
        this.employmentType = employmentType;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }
}
