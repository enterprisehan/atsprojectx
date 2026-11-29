package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.dto.LogisticsSubmitRequest;
import com.handigital.talenthiring.applicationservice.entity.Application;

/**
 * Service to dispatch confirmation emails to candidates and alert emails
 * to HR Administration upon onboarding/logistics form submission.
 */
public interface LogisticsEmailService {

    /**
     * Dispatches confirmation email to candidate and notification alert to HR Admin.
     *
     * @param application the application for which logistics were submitted
     * @param request     the submitted logistics details
     */
    void sendLogisticsSubmittedEmails(Application application, LogisticsSubmitRequest request);
}

