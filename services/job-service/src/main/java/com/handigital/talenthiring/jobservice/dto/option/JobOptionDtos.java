package com.handigital.talenthiring.jobservice.dto.option;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.Map;

/** Request / response shapes of the job business-option API (V19). */
public final class JobOptionDtos {

    private JobOptionDtos() {
    }

    public record OptionResponse(
            String category,
            String code,
            String label,
            String description,
            int sortOrder,
            boolean active,
            boolean systemDefault,
            Map<String, Object> attributes,
            int version,
            OffsetDateTime updatedAt
    ) {
    }

    public record CategoryResponse(
            String code,
            String label,
            String description,
            String selection,
            boolean requiredForFreelancer,
            int sortOrder,
            Map<String, Object> attributeSchema
    ) {
    }

    /** How many jobs reference an option: shown before a change, and returned when a change is refused. */
    public record UsageResponse(String category, String code, long openJobs, long totalJobs) {
    }

    public record CreateOptionRequest(
            @NotBlank @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,49}$",
                    message = "code must be 2-50 characters: an upper-case letter, then upper-case letters, digits or _")
            String code,
            @NotBlank @Size(max = 100) String label,
            @Size(max = 500) String description,
            @Min(0) Integer sortOrder,
            Map<String, Object> attributes
    ) {
    }

    /**
     * The code is not editable. {@code version} is the option's current version
     * (optimistic locking); {@code acknowledgeImpact} must be true to change a
     * behavioural attribute of an option that jobs already use.
     */
    public record UpdateOptionRequest(
            @NotBlank @Size(max = 100) String label,
            @Size(max = 500) String description,
            @Min(0) Integer sortOrder,
            Map<String, Object> attributes,
            @NotNull Integer version,
            Boolean acknowledgeImpact
    ) {
    }
}
