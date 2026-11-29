package com.handigital.talenthiring.applicationservice.mapper;

import com.handigital.talenthiring.applicationservice.dto.ApplicationResponse;
import com.handigital.talenthiring.applicationservice.entity.Application;
import org.springframework.stereotype.Component;

@Component
public class ApplicationMapper {

    public ApplicationResponse toResponse(Application application) {

        ApplicationResponse response = new ApplicationResponse();

        response.setId(application.getId());
        response.setTenantId(application.getTenantId());
        response.setCandidateId(application.getCandidateId());
        response.setJobId(application.getJobId());
        response.setSource(application.getSource());
        response.setStatus(application.getStatus());

        response.setResumeDocumentId(application.getResumeDocumentId());
        response.setResumePresent(application.getResumePresent());
        response.setAnswers(application.getAnswers());
        response.setAiScreeningResult(application.getAiScreeningResult());
        response.setLogistics(application.getLogistics());
        response.setLogisticsSubmittedAt(
                application.getLogisticsSubmittedAt()
        );
        response.setJdConfirmedAt(
                application.getJdConfirmedAt()
        );
        response.setDuplicate(application.getDuplicate());
        response.setRecruiter(application.getRecruiter());
        response.setRecruiterUserId(application.getRecruiterUserId());
        response.setCreatedAt(application.getCreatedAt());
        response.setUpdatedAt(application.getUpdatedAt());

        return response;
    }
}