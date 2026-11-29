package com.handigital.talenthiring.authservice.controller;

import com.handigital.talenthiring.authservice.client.audit.AuditClient;
import com.handigital.talenthiring.authservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.authservice.dto.ModuleResponse;
import com.handigital.talenthiring.authservice.dto.RoleResponse;
import com.handigital.talenthiring.authservice.dto.RoleUpsertRequest;
import com.handigital.talenthiring.authservice.permissions.Modules;
import com.handigital.talenthiring.authservice.security.AuthenticatedUser;
import com.handigital.talenthiring.authservice.security.StaffAccess;
import com.handigital.talenthiring.authservice.service.PermissionService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/roles")
@PreAuthorize(StaffAccess.USER_MANAGE)
public class RolesController {

    private final PermissionService permissionService;

    @Autowired(required = false)
    private AuditClient auditClient;

    public RolesController(PermissionService permissionService) {
        this.permissionService = permissionService;
    }

    @GetMapping("/modules")
    public ResponseEntity<List<ModuleResponse>> modules() {
        return ResponseEntity.ok(Modules.CATALOG.stream().map(ModuleResponse::from).toList());
    }

    @GetMapping
    public ResponseEntity<List<RoleResponse>> listRoles(@AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok(permissionService.listRoles(principal.tenantId())
                .stream().map(RoleResponse::from).toList());
    }

    @PostMapping
    public ResponseEntity<RoleResponse> createRole(@Valid @RequestBody RoleUpsertRequest request,
                                                   @AuthenticationPrincipal AuthenticatedUser principal) {
        String roleName = request.name() != null ? request.name() : request.label();
        var view = permissionService.createRole(principal.tenantId(),
                roleName, request.label(), request.description(), request.modules(), request.admin());

        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("ROLE_CREATED")
                    .module("AUTH")
                    .entityType("role")
                    .entityId(roleName)
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(principal != null && principal.username() != null ? principal.username() : "system")
                    .actorRole(principal != null ? principal.userType() : "SYSTEM_ADMIN")
                    .tenantId(principal != null ? principal.tenantId() : null)
                    .detail("Role created: " + roleName)
                    .outcome("SUCCESS")
                    .build());
        }

        return ResponseEntity.ok(RoleResponse.from(view));
    }

    @PutMapping("/{name}")
    public ResponseEntity<RoleResponse> updateRole(@PathVariable String name,
                                                   @Valid @RequestBody RoleUpsertRequest request,
                                                   @AuthenticationPrincipal AuthenticatedUser principal) {
        var view = permissionService.updateRole(principal.tenantId(), name, request.label(),
                request.description(), request.modules(), request.admin());

        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("ROLE_UPDATED")
                    .module("AUTH")
                    .entityType("role")
                    .entityId(name)
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(principal != null && principal.username() != null ? principal.username() : "system")
                    .actorRole(principal != null ? principal.userType() : "SYSTEM_ADMIN")
                    .tenantId(principal != null ? principal.tenantId() : null)
                    .detail("Role updated: " + name)
                    .outcome("SUCCESS")
                    .build());
        }

        return ResponseEntity.ok(RoleResponse.from(view));
    }

    @DeleteMapping("/{name}")
    public ResponseEntity<Void> deleteRole(@PathVariable String name,
                                           @AuthenticationPrincipal AuthenticatedUser principal) {
        permissionService.deleteRole(principal.tenantId(), name);

        if (auditClient != null) {
            auditClient.emit(AuditEventPayload.builder()
                    .action("ROLE_DELETED")
                    .module("AUTH")
                    .entityType("role")
                    .entityId(name)
                    .actorId(principal != null ? principal.userId() : null)
                    .actorName(principal != null && principal.username() != null ? principal.username() : "system")
                    .actorRole(principal != null ? principal.userType() : "SYSTEM_ADMIN")
                    .tenantId(principal != null ? principal.tenantId() : null)
                    .detail("Role deleted: " + name)
                    .outcome("SUCCESS")
                    .build());
        }

        return ResponseEntity.noContent().build();
    }
}
