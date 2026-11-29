package com.handigital.talenthiring.authservice.dto;

import java.util.List;

public record RecruitersListResponse(List<String> recruiters, List<String> management) {
}
