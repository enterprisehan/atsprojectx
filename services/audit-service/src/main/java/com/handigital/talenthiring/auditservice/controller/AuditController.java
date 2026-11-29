package com.handigital.talenthiring.auditservice.controller;

import com.handigital.talenthiring.auditservice.dto.ApiResponse;
import com.handigital.talenthiring.auditservice.dto.AuditEventIngestRequest;
import com.handigital.talenthiring.auditservice.dto.AuditEventResponse;
import com.handigital.talenthiring.auditservice.dto.AuditEventSearchCriteria;
import com.handigital.talenthiring.auditservice.security.AuthenticatedUser;
import com.handigital.talenthiring.auditservice.security.ServicePrincipal;
import com.handigital.talenthiring.auditservice.service.AuditEventService;
import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1/audit")
public class AuditController {

    private final AuditEventService auditEventService;

    public AuditController(AuditEventService auditEventService) {
        this.auditEventService = auditEventService;
    }

    /**
     * Ingestion endpoint for trusted services.
     */
    @PostMapping("/events")
    @PreAuthorize("hasAuthority('SCOPE_audit.events:write')")
    public ResponseEntity<ApiResponse<AuditEventResponse>> ingest(
            @Valid @RequestBody AuditEventIngestRequest request,
            @AuthenticationPrincipal ServicePrincipal principal
    ) {
        try {
            AuditEventResponse response = auditEventService.ingest(request, principal);
            return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(response));
        } catch (DataIntegrityViolationException dive) {
            // Safe duplicate handling on concurrent submissions: return the committed event
            AuditEventResponse existing = auditEventService.getByEventId(request.eventId());
            if (existing != null) {
                return ResponseEntity.ok(ApiResponse.ok(existing));
            }
            throw dive;
        }
    }

    /**
     * Search endpoint for staff users with audit.view permission.
     */
    @GetMapping
    @PreAuthorize("hasAuthority('audit.view')")
    public ApiResponse<List<AuditEventResponse>> search(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actor,
            @RequestParam(name = "entity_type", required = false) String entityTypeSnake,
            @RequestParam(name = "entityType", required = false) String entityTypeCamel,
            @RequestParam(name = "entity_id", required = false) String entityIdSnake,
            @RequestParam(name = "entityId", required = false) String entityIdCamel,
            @RequestParam(name = "source_service", required = false) String sourceServiceSnake,
            @RequestParam(name = "sourceService", required = false) String sourceServiceCamel,
            @RequestParam(required = false) String outcome,
            @RequestParam(name = "tenant_id", required = false) String tenantIdSnake,
            @RequestParam(name = "tenantId", required = false) String tenantIdCamel,
            @RequestParam(name = "include_security", required = false) Boolean includeSecuritySnake,
            @RequestParam(name = "includeSecurity", required = false) Boolean includeSecurityCamel,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        String entityType = entityTypeSnake != null ? entityTypeSnake : entityTypeCamel;
        String entityId = entityIdSnake != null ? entityIdSnake : entityIdCamel;
        String sourceService = sourceServiceSnake != null ? sourceServiceSnake : sourceServiceCamel;
        String tenantId = tenantIdSnake != null ? tenantIdSnake : tenantIdCamel;
        boolean includeSecurity = Boolean.TRUE.equals(includeSecuritySnake != null ? includeSecuritySnake : includeSecurityCamel);

        AuditEventSearchCriteria criteria = new AuditEventSearchCriteria(
                tenantId,
                action,
                actor,
                entityType,
                entityId,
                sourceService,
                outcome,
                from,
                to,
                limit,
                offset,
                includeSecurity
        );

        List<AuditEventResponse> results = auditEventService.search(criteria, user);
        return ApiResponse.ok(results);
    }

    /**
     * Single event detail endpoint for staff users with audit.view permission.
     */
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('audit.view')")
    public ApiResponse<AuditEventResponse> getById(
            @PathVariable String id,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        AuditEventResponse response = auditEventService.getById(id, user);
        return ApiResponse.ok(response);
    }
}
