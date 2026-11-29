package com.handigital.talenthiring.authservice.dto;

/** Staff row for the user-management list — includes the resolved role label,
 * mirroring Python's {@code UserService._staff_row}. */
public record StaffResponse(Integer id, String username, String name, String email, String userType,
                             String roleLabel, Boolean active, Boolean verified, String department) {
}
