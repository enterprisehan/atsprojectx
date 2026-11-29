package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Coordinates atomic interview persistence and application-service status updates
 * in dedicated transaction boundaries.
 *
 * Runs scheduling in an isolated transaction so that:
 * 1. Interview persistence and application status advancement are atomic.
 * 2. If a concurrent duplicate violates the database unique constraint,
 *    the aborted transaction rolls back cleanly without marking outer transactions
 *    as rollback-only.
 * 3. Winning interview queries can run in an unpoisoned read transaction.
 */
@Component
public class InterviewSchedulingCoordinator {

    private final InterviewRepository interviewRepository;
    private final ApplicationServiceClient applicationServiceClient;

    public InterviewSchedulingCoordinator(InterviewRepository interviewRepository,
                                          ApplicationServiceClient applicationServiceClient) {
        this.interviewRepository = interviewRepository;
        this.applicationServiceClient = applicationServiceClient;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Interview performSchedule(Interview interview, UUID applicationId, String actionToApply, String bearer) {
        Interview saved = interviewRepository.saveAndFlush(interview);
        applicationServiceClient.updateApplicationStatus(applicationId, actionToApply, null, bearer);
        return saved;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public List<Interview> findExisting(String tenantId, UUID applicationId) {
        return interviewRepository.findAllByTenantIdAndApplicationIdOrderByScheduledAtAsc(tenantId, applicationId);
    }
}
