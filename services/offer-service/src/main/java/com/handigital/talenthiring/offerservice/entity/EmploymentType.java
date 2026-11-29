package com.handigital.talenthiring.offerservice.entity;

/**
 * job-service's employment types (CONSULTANT included, decision A of the
 * migration plan), so an offer can carry its job's type unchanged, plus FREELANCER — the one type that routes a hire to the
 * Freelancer Portal instead of HRMS payroll.
 */
public enum EmploymentType {
    FULL_TIME,
    PART_TIME,
    CONTRACT,
    CONSULTANT,
    INTERNSHIP,
    TEMPORARY,
    FREELANCER
}
