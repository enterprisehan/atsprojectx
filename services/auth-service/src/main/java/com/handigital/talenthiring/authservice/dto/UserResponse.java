package com.handigital.talenthiring.authservice.dto;

import com.handigital.talenthiring.authservice.entity.User;

/**
 * Public user representation — mirrors Python's {@code User.serialize()}.
 * {@code otp} is deliberately never included: it is a live password-reset
 * credential, and returning it from any endpoint that emits a serialized user
 * hands out account takeover (same rationale as the Python comment it's copied from).
 */
public record UserResponse(Integer id, String tenantId, String username, String name, String email,
                            String userType, String client, String department, Boolean active,
                            Boolean verified, String createdBy, String registrationCompleted) {

    public static UserResponse from(User u) {
        return new UserResponse(u.getId(), u.getTenantId(), u.getUsername(), u.getName(), u.getEmail(),
                u.getUserType(), u.getClient(), u.getDepartment(), u.getActive(), u.getVerified(),
                u.getCreatedBy(), u.getRegistrationCompleted());
    }
}
