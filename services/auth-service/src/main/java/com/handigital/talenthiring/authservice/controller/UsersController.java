package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.dto.*;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.NotFoundException;
import com.handigital.talenthiring.authservice.exception.PermissionDeniedException;
import com.handigital.talenthiring.authservice.permissions.Perm;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import com.handigital.talenthiring.authservice.security.AuthenticatedUser;
import com.handigital.talenthiring.authservice.security.StaffAccess;
import com.handigital.talenthiring.authservice.service.AuthService;
import com.handigital.talenthiring.authservice.service.PermissionService;
import com.handigital.talenthiring.authservice.service.UserService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * User-management endpoints — 1:1 with Python's {@code app/api/v1/users.py}.
 * The whole router requires a valid access token (matches Python's router-level
 * {@code Depends(get_current_user)} — previously several of these routes were
 * fully unauthenticated in the legacy app).
 */
@RestController
@RequestMapping("/api/v1/users")
public class UsersController {

    private final UserService userService;
    private final AuthService authService;
    private final PermissionService permissionService;
    private final UserRepository userRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.handigital.talenthiring.authservice.client.audit.AuditClient auditClient;

    public UsersController(UserService userService, AuthService authService,
                            PermissionService permissionService, UserRepository userRepository) {
        this.userService = userService;
        this.authService = authService;
        this.permissionService = permissionService;
        this.userRepository = userRepository;
    }

    @GetMapping("/me")
    public ResponseEntity<MeResponse> me(@AuthenticationPrincipal AuthenticatedUser principal) {
        User user = loadActor(principal);
        MeResponse response = new MeResponse(
                UserResponse.from(user),
                user.getUserType(),
                permissionService.roleLabel(user.getTenantId(), user.getUserType()),
                permissionService.permissionsFor(user.getTenantId(), user.getUserType()),
                permissionService.modulesFor(user.getTenantId(), user.getUserType()));
        return ResponseEntity.ok(response);
    }

    @GetMapping("/staff")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<?> listStaff(@AuthenticationPrincipal AuthenticatedUser principal,
                                        @RequestParam(required = false) Integer page,
                                        @RequestParam(defaultValue = "20") int size) {
        if (page == null) {
            return ResponseEntity.ok(userService.listStaff(principal.tenantId()));
        }
        return ResponseEntity.ok(userService.listStaffPage(principal.tenantId(), page, size));
    }

    @PostMapping("/staff")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<UserResponse> createStaff(@Valid @RequestBody CreateStaffRequest request,
                                                       @AuthenticationPrincipal AuthenticatedUser principal) {
        User actor = loadActor(principal);
        User created = authService.createStaff(actor, request.username(), request.name(), request.email(),
                request.userType(), request.password(), request.department());
        if (auditClient != null) {
            auditClient.emit(com.handigital.talenthiring.authservice.client.audit.AuditEventPayload.builder()
                    .action("USER_CREATED")
                    .module("AUTH")
                    .entityType("user")
                    .entityId(String.valueOf(created.getId()))
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(principal != null && principal.username() != null ? principal.username() : "system")
                    .actorRole(principal != null ? principal.userType() : "SYSTEM_ADMIN")
                    .tenantId(principal != null ? principal.tenantId() : null)
                    .detail("Staff user created: " + created.getUsername())
                    .outcome("SUCCESS")
                    .build());
        }
        return ResponseEntity.ok(UserResponse.from(created));
    }

    @PatchMapping("/staff/{userId}")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<UserResponse> updateStaff(@PathVariable Integer userId,
                                                       @Valid @RequestBody UpdateStaffRequest request,
                                                       @AuthenticationPrincipal AuthenticatedUser principal) {
        UserResponse resp = userService.updateStaff(principal.tenantId(), userId, request.department());
        if (auditClient != null) {
            auditClient.emit(com.handigital.talenthiring.authservice.client.audit.AuditEventPayload.builder()
                    .action("USER_UPDATED")
                    .module("AUTH")
                    .entityType("user")
                    .entityId(String.valueOf(userId))
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(principal != null && principal.username() != null ? principal.username() : "system")
                    .actorRole(principal != null ? principal.userType() : "SYSTEM_ADMIN")
                    .tenantId(principal != null ? principal.tenantId() : null)
                    .detail("Staff user updated: ID " + userId)
                    .outcome("SUCCESS")
                    .build());
        }
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/recruiters")
    @PreAuthorize(StaffAccess.STAFF_ONLY)
    public ResponseEntity<RecruitersListResponse> getRecruiters(@AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(userService.getRecruitersAndManagement(principal.tenantId()));
    }

    /**
     * Id → display-name lookup, tenant-scoped. Any staff user may call it (like
     * the pickers): it returns nothing beyond id and name, so it does not need
     * the {@code user.manage} that guards {@code /staff}. Candidate accounts may
     * not: it is a staff directory.
     */
    @GetMapping("/names")
    @PreAuthorize(StaffAccess.STAFF_ONLY)
    public ResponseEntity<List<UserNameResponse>> userNames(@AuthenticationPrincipal AuthenticatedUser principal,
                                                            @RequestParam(required = false) List<Integer> ids) {
        return ResponseEntity.ok(userService.getUserNames(principal.tenantId(), ids));
    }

    @GetMapping("/recruiter-options")
    @PreAuthorize(StaffAccess.STAFF_ONLY)
    public ResponseEntity<UserOptionsResponse> recruiterOptions(@AuthenticationPrincipal AuthenticatedUser principal,
                                                                    @RequestParam(required = false) String department) {
        return ResponseEntity.ok(userService.getRecruiterOptions(principal.tenantId(), department));
    }

    @GetMapping("/hiring-manager-options")
    @PreAuthorize(StaffAccess.STAFF_ONLY)
    public ResponseEntity<UserOptionsResponse> hiringManagerOptions(@AuthenticationPrincipal AuthenticatedUser principal,
                                                                        @RequestParam(required = false) String department) {
        return ResponseEntity.ok(userService.getHiringManagerOptions(principal.tenantId(), department));
    }

    @GetMapping("/attendee-options")
    @PreAuthorize(StaffAccess.STAFF_ONLY)
    public ResponseEntity<UserOptionsResponse> attendeeOptions(@AuthenticationPrincipal AuthenticatedUser principal,
                                                                  @RequestParam(required = false) String department) {
        return ResponseEntity.ok(userService.getAttendeeOptions(principal.tenantId(), department));
    }

    @PostMapping("/disable")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<MessageResponse> disableUser(@Valid @RequestBody DisableUserRequest request,
                                                          @AuthenticationPrincipal AuthenticatedUser principal) {
        User actor = loadActor(principal);
        String message = userService.disableUser(actor, request.userName(), request.userStatus());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @PostMapping("/active")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<ActiveUsersResponse> activeUsers(@Valid @RequestBody ActiveUsersRequest request,
                                                              @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(userService.listActiveUsers(principal.tenantId(), request.userName()));
    }

    @PostMapping("/deactivate")
    @PreAuthorize(StaffAccess.USER_MANAGE)
    public ResponseEntity<DeactivateUserResponse> deactivateUser(@Valid @RequestBody DeactivateUserRequest request,
                                                                     @AuthenticationPrincipal AuthenticatedUser principal) {
        User actor = loadActor(principal);
        DeactivateUserResponse resp = userService.deactivateUser(actor, request.userName(), request.userStatus());
        if (auditClient != null) {
            auditClient.emit(com.handigital.talenthiring.authservice.client.audit.AuditEventPayload.builder()
                    .action(Boolean.TRUE.equals(request.userStatus()) ? "USER_ACTIVATED" : "USER_DEACTIVATED")
                    .module("AUTH")
                    .entityType("user")
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(principal != null && principal.username() != null ? principal.username() : "system")
                    .actorRole(principal != null ? principal.userType() : "SYSTEM_ADMIN")
                    .tenantId(principal != null ? principal.tenantId() : null)
                    .detail("User " + request.userName() + " status set to " + request.userStatus())
                    .outcome("SUCCESS")
                    .build());
        }
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/{userId}/image")
    public ResponseEntity<MessageResponse> uploadImage(@PathVariable Integer userId,
                                                          @Valid @RequestBody UploadImageRequest request,
                                                          @AuthenticationPrincipal AuthenticatedUser principal) {
        requireSelfOrUserManage(principal, userId);
        String message = userService.uploadImage(principal.tenantId(), userId, request.image(),
                request.filename(), request.imageDeleteStatus());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    @GetMapping("/{userId}/image")
    public ResponseEntity<byte[]> getImage(@PathVariable Integer userId,
                                             @AuthenticationPrincipal AuthenticatedUser principal) {
        // Staff may read any avatar in their tenant (avatars are shown across the
        // staff app); a candidate account only its own.
        if (principal.isCandidate() && !principal.userId().equals(userId)) {
            throw new PermissionDeniedException("You may only view your own profile image");
        }
        UserService.ImageData image = userService.getImage(principal.tenantId(), userId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.mimeType()))
                .body(image.bytes());
    }

    @PostMapping("/{userId}/image/delete")
    public ResponseEntity<MessageResponse> deleteImage(@PathVariable Integer userId,
                                                          @Valid @RequestBody DeleteImageRequest request,
                                                          @AuthenticationPrincipal AuthenticatedUser principal) {
        requireSelfOrUserManage(principal, userId);
        String message = userService.deleteImage(principal.tenantId(), userId, request.imageDeleteStatus());
        return ResponseEntity.ok(new MessageResponse(message));
    }

    /** Only the account owner, or a staff caller holding USER_MANAGE, may act on
     * an avatar — without this any authenticated account could overwrite or
     * delete any other account's image by id (mirrors Python's fix comment).
     * A candidate account acts only on its own, whatever its role grants. */
    private void requireSelfOrUserManage(AuthenticatedUser principal, Integer userId) {
        if (principal.userId().equals(userId)) {
            return;
        }
        if (!principal.isCandidate()
                && permissionService.hasPermission(principal.tenantId(), principal.userType(), Perm.USER_MANAGE)) {
            return;
        }
        throw new PermissionDeniedException("You may only modify your own profile image");
    }

    private User loadActor(AuthenticatedUser principal) {
        return userRepository.findById(principal.userId())
                .orElseThrow(() -> new NotFoundException("User not found"));
    }
}
