package com.handigital.talenthiring.applicationservice.dto;

import com.handigital.talenthiring.applicationservice.service.ApplicationService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * Moves many applications to one target status.
 *
 * Example:
 * {
 *   "applicationIds": ["762bb9ae-a48d-4eaf-8704-df3ca8435ea4"],
 *   "status": "SCREENING_SELECTED"
 * }
 *
 * The status is an {@code ApplicationStatus} name. It is bound as a string so
 * an unknown value is reported by the service with a clear message instead of
 * a JSON parse error. No reason is accepted: reason-required transitions are
 * refused in bulk and must be made one application at a time.
 */
public class BulkApplicationStatusRequest {

    @NotEmpty
    @Size(max = ApplicationService.MAX_BULK_APPLICATIONS)
    private List<UUID> applicationIds;

    @NotBlank
    private String status;

    public List<UUID> getApplicationIds() {
        return applicationIds;
    }

    public void setApplicationIds(List<UUID> applicationIds) {
        this.applicationIds = applicationIds;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
