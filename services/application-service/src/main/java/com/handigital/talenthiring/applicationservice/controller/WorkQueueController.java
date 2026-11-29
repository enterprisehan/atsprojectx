package com.handigital.talenthiring.applicationservice.controller;

import com.handigital.talenthiring.applicationservice.dto.ApiResponse;
import com.handigital.talenthiring.applicationservice.dto.PagedResponse;
import com.handigital.talenthiring.applicationservice.dto.QueueItemResponse;
import com.handigital.talenthiring.applicationservice.dto.QueueSummaryResponse;
import com.handigital.talenthiring.applicationservice.service.WorkQueueService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Role-based work queues (Python {@code GET /candidates/queues} and
 * {@code /candidates/queues/{key}}). Hosted here because Application Service
 * owns pipeline status and the transition graph the queues are derived from.
 * Both endpoints require {@code candidate.view}, as the Python routes did.
 */
@RestController
@RequestMapping("/api/v1/applications/queues")
public class WorkQueueController {

    private final WorkQueueService workQueueService;

    public WorkQueueController(WorkQueueService workQueueService) {
        this.workQueueService = workQueueService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<List<QueueSummaryResponse>> listQueues() {
        return ApiResponse.ok(workQueueService.summary());
    }

    @GetMapping("/{key}")
    @PreAuthorize("hasAuthority('candidate.view')")
    public ApiResponse<PagedResponse<QueueItemResponse>> queueItems(
            @PathVariable String key,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return ApiResponse.ok(workQueueService.list(key, page, size));
    }
}
