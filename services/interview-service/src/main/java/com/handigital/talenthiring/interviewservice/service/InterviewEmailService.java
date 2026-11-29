package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.entity.Interview;

import java.util.Collection;

public interface InterviewEmailService {

    void sendInterviewScheduledEmail(
            Interview interview,
            String candidateEmail,
            String candidateName,
            String jobTitle,
            Collection<String> ccEmails
    );

    void sendInterviewRescheduledEmail(
            Interview interview,
            String candidateEmail,
            String candidateName,
            String jobTitle,
            Collection<String> ccEmails,
            String reason
    );

    void sendInterviewCancelledEmail(
            Interview interview,
            String candidateEmail,
            String candidateName,
            String jobTitle,
            Collection<String> ccEmails,
            String reason
    );
}
