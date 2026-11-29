package com.handigital.talenthiring.authservice.dto;

import java.util.List;

/**
 * A department-filtered picker result. {@code matchedDepartment=false} means
 * the department filter matched nobody and the list fell back to everyone —
 * mirrors Python's {@code get_recruiter_options}/{@code get_hiring_manager_options}
 * fallback so an under-tagged department never leaves the picker empty.
 */
public record UserOptionsResponse(List<UserOptionResponse> options, boolean matchedDepartment) {
}
