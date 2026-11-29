package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.entity.EmploymentType;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * The one boundary mapping from Java employment types to HRMS master-data
 * spelling (decision A, migration plan Batch 2). HRMS validates against its own
 * table and rejects unknown values, so the spelling must match it exactly.
 * TEMPORARY has no HRMS value: onboarding rejects it until open question Q1 is
 * answered.
 */
public final class EmploymentTypes {

    private static final Map<EmploymentType, String> TO_HRMS = new EnumMap<>(EmploymentType.class);

    static {
        TO_HRMS.put(EmploymentType.FULL_TIME, "Full Time");
        TO_HRMS.put(EmploymentType.PART_TIME, "Part Time");
        TO_HRMS.put(EmploymentType.CONTRACT, "Contract");
        TO_HRMS.put(EmploymentType.CONSULTANT, "Consultant");
        TO_HRMS.put(EmploymentType.INTERNSHIP, "Intern");
        TO_HRMS.put(EmploymentType.FREELANCER, "Freelancer");
    }

    private EmploymentTypes() {
    }

    public static Optional<String> toHrms(EmploymentType employmentType) {
        return Optional.ofNullable(TO_HRMS.get(employmentType));
    }
}
