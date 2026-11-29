package com.handigital.talenthiring.authservice.dto;

import jakarta.validation.constraints.Size;

/** PATCH /users/staff/{id}. Only department is editable here, matching Python
 * exactly — name/email/role have no edit path yet in either implementation. */
public record UpdateStaffRequest(@Size(max = 100) String department) {
}
