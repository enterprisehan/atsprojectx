package com.handigital.talenthiring.authservice.dto;

import java.util.List;

/** Legacy quirk preserved verbatim from Python: this endpoint does NOT persist
 * any status change, it only returns the refreshed management/recruiter lists. */
public record ActiveUsersResponse(String message, String username,
                                   List<UserResponse> activeUsersManager,
                                   List<UserResponse> activeUsersRecruiter) {
}
