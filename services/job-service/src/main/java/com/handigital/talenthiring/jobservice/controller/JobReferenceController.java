package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.ApiResponse;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * Read-only reference data for workflow types (V20, decision D5): employment
 * types and work modes, with their labels and rules, straight from the enums.
 * They decide which workflow runs, so they are NOT admin-editable (unlike the
 * business options under /options). Not tenant-specific and not sensitive, so
 * it is public (the candidate-facing offer review shows employment-type labels).
 */
@RestController
@RequestMapping("/api/v1/jobs")
public class JobReferenceController {

    public static final String REFERENCE_PATH = "/api/v1/jobs/reference";

    public record EmploymentTypeRef(String code, String label, boolean fixedTerm, String payPeriod,
                                    String commercialTrack) {
    }

    public record WorkModeRef(String code, String label, boolean locationRequired) {
    }

    public record Reference(List<EmploymentTypeRef> employmentTypes, List<WorkModeRef> workModes) {
    }

    static final Reference REFERENCE = new Reference(
            Arrays.stream(EmploymentType.values())
                    .map(t -> new EmploymentTypeRef(t.name(), t.label(), t.isFixedTerm(), t.payPeriod().name(),
                            t.commercialTrack().name()))
                    .toList(),
            Arrays.stream(WorkMode.values())
                    .map(m -> new WorkModeRef(m.name(), m.label(), m.isLocationRequired()))
                    .toList());

    @GetMapping("/reference")
    public ResponseEntity<ApiResponse<Reference>> reference() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic())
                .body(ApiResponse.ok(REFERENCE));
    }
}
