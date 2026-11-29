package com.handigital.talenthiring.interviewservice.repository;

import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface InterviewFeedbackRepository extends JpaRepository<InterviewFeedback, UUID> {

    Optional<InterviewFeedback> findByTenantIdAndInterviewIdAndCreatorUserId(String tenantId, UUID interviewId, Integer creatorUserId);

    java.util.List<InterviewFeedback> findAllByTenantIdAndInterviewIdOrderByCreatedAtAsc(String tenantId, UUID interviewId);

    Optional<InterviewFeedback> findByIdAndTenantId(UUID id, String tenantId);

    boolean existsByTenantIdAndInterviewId(String tenantId, UUID interviewId);

    java.util.List<InterviewFeedback> findAllByTenantId(String tenantId);

    java.util.List<InterviewFeedback> findAllByTenantIdAndInterviewIdIn(String tenantId, java.util.Collection<UUID> interviewIds);
}
