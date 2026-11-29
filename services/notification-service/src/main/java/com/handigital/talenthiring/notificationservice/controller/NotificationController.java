package com.handigital.talenthiring.notificationservice.controller;

import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest;
import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeResponse;
import com.handigital.talenthiring.notificationservice.security.SecurityConfig;
import com.handigital.talenthiring.notificationservice.security.ServicePrincipal;
import com.handigital.talenthiring.notificationservice.service.NotificationIntakeService;
import com.handigital.talenthiring.notificationservice.service.NotificationIntakeService.IntakeResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service intake (SecurityConfig's internal chain, scope
 * notification.notifications:write). The only endpoint this service exposes;
 * never part of any /api surface. The caller, its tenant and its event come
 * from the verified service token alone.
 */
@RestController
public class NotificationController {

    private final NotificationIntakeService intakeService;

    public NotificationController(NotificationIntakeService intakeService) {
        this.intakeService = intakeService;
    }

    @PostMapping(path = SecurityConfig.NOTIFICATIONS_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<NotificationIntakeResponse> accept(
            @AuthenticationPrincipal ServicePrincipal caller,
            @Valid @RequestBody NotificationIntakeRequest request) {
        if (caller == null) {
            // Unreachable through the internal chain; refuse rather than run without a tenant.
            throw new InsufficientAuthenticationException("Not authenticated.");
        }
        IntakeResult result = intakeService.accept(caller, request);
        return result.created()
                ? ResponseEntity.status(HttpStatus.ACCEPTED).body(NotificationIntakeResponse.accepted(result.notificationId()))
                : ResponseEntity.ok(NotificationIntakeResponse.alreadyAccepted(result.notificationId()));
    }
}
