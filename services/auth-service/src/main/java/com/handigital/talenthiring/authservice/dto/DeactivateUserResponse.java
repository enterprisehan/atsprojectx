package com.handigital.talenthiring.authservice.dto;

import java.util.List;

public record DeactivateUserResponse(List<String> messages, List<UserActiveStatus> users) {
}
