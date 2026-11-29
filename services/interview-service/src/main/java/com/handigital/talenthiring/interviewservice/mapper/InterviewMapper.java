package com.handigital.talenthiring.interviewservice.mapper;

import com.handigital.talenthiring.interviewservice.dto.InterviewAttendeeResponse;
import com.handigital.talenthiring.interviewservice.dto.InterviewResponse;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewAttendee;
import org.springframework.stereotype.Component;

@Component
public class InterviewMapper {

    /** Must be called inside a transaction — attendees are loaded lazily. */
    public InterviewResponse toResponse(Interview interview) {
        return toResponse(interview, null);
    }

    public InterviewResponse toResponse(Interview interview, com.handigital.talenthiring.interviewservice.entity.InterviewFeedback feedback) {
        Boolean hasFeedback = feedback != null;
        String recommendation = feedback != null && feedback.getRecommendation() != null
                ? feedback.getRecommendation().name()
                : null;
        Integer feedbackUserId = feedback != null
                ? (feedback.getUpdatedByUserId() != null ? feedback.getUpdatedByUserId() : feedback.getCreatorUserId())
                : null;

        return new InterviewResponse(
                interview.getId(),
                interview.getApplicationId(),
                interview.getCandidateId(),
                interview.getJobId(),
                interview.getCreatorUserId(),
                interview.getSubject(),
                interview.getRound(),
                interview.getMode(),
                interview.getScheduledAt(),
                interview.getEndAt(),
                interview.getLocation(),
                interview.getJoinUrl(),
                interview.getInstructions(),
                interview.getStatus(),
                interview.getCancelledAt(),
                interview.getCancellationReason(),
                interview.getAttendees().stream().map(this::toAttendeeResponse).toList(),
                interview.getCreatedAt(),
                interview.getUpdatedAt(),
                hasFeedback,
                recommendation,
                feedbackUserId
        );
    }

    public InterviewAttendeeResponse toAttendeeResponse(InterviewAttendee attendee) {
        return new InterviewAttendeeResponse(
                attendee.getId(),
                attendee.getEmail(),
                attendee.getUserId(),
                attendee.getCreatedAt()
        );
    }
}
