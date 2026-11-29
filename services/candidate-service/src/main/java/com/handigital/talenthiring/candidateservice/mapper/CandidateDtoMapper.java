package com.handigital.talenthiring.candidateservice.mapper;

import com.handigital.talenthiring.candidateservice.dto.request.CandidateCreateRequest;
import com.handigital.talenthiring.candidateservice.dto.request.CandidateUpdateRequest;
import com.handigital.talenthiring.candidateservice.entity.Candidate;
import org.springframework.stereotype.Component;

/**
 * Note: neither {@link #toCandidate} nor {@link #updateCandidate} touches the
 * request's {@code resume} (Base64) field — resume handling now goes through
 * Document Service and is orchestrated by {@code CandidateServiceImpl}
 * (decode/validate, upload, set {@code resumeDocumentId}), since it requires
 * the candidate's real ID and the caller's bearer token, neither of which
 * this mapper has. Callers must read {@code request.getResume()} themselves
 * and pass it to the service layer.
 */
@Component
public class CandidateDtoMapper {

    public Candidate toCandidate(
            CandidateCreateRequest request,
            String tenantId
    ) {
        Candidate candidate = new Candidate();

        candidate.setTenantId(tenantId);
        candidate.setName(request.getName());
        candidate.setMobile(request.getMobile());
        candidate.setEmail(request.getEmail() != null ? request.getEmail().trim().toLowerCase(java.util.Locale.ROOT) : null);
        candidate.setClient(request.getClient());
        candidate.setCurrentCompany(request.getCurrentCompany());
        candidate.setPosition(request.getPosition());
        candidate.setProfile(request.getProfile());
        candidate.setCurrentJobLocation(request.getCurrentJobLocation());
        candidate.setPreferredJobLocation(request.getPreferredJobLocation());
        candidate.setSkills(request.getSkills());
        candidate.setQualifications(request.getQualifications());
        candidate.setExperience(request.getExperience());
        candidate.setRelevantExperience(request.getRelevantExperience());
        candidate.setCurrentCtc(request.getCurrentCtc());
        candidate.setExpectedCtc(request.getExpectedCtc());
        candidate.setNoticePeriod(request.getNoticePeriod());
        candidate.setLastWorkingDate(request.getLastWorkingDate());
        candidate.setBuyout(request.getBuyout());
        candidate.setHoldingOffer(request.getHoldingOffer());
        candidate.setRecruiter(request.getRecruiter());
        candidate.setManagement(request.getManagement());
        candidate.setReasonForJobChange(request.getReasonForJobChange());
        candidate.setRemarks(request.getRemarks());
        candidate.setComments(request.getComments());
        candidate.setLinkedinUrl(request.getLinkedinUrl());
        candidate.setServingNoticePeriod(request.getServingNoticePeriod());
        candidate.setPeriodOfNotice(request.getPeriodOfNotice());
        candidate.setReference(request.getReference());
        candidate.setReferenceName(request.getReferenceName());
        candidate.setReferencePosition(request.getReferencePosition());
        candidate.setReferenceInformation(request.getReferenceInformation());
        candidate.setFirstName(request.getFirstName());
        candidate.setLastName(request.getLastName());
        candidate.setAddress(request.getAddress());
        candidate.setCountry(request.getCountry());
        candidate.setState(request.getState());
        candidate.setCity(request.getCity());
        candidate.setWorkAuthorization(request.getWorkAuthorization());

        applyOfferFields(
                candidate,
                request.getTotalOffers(),
                request.getHighestPackage()
        );

        return candidate;
    }

    public void updateCandidate(
            Candidate candidate,
            CandidateUpdateRequest request
    ) {
        if (request.getName() != null) {
            candidate.setName(request.getName());
        }
        if (request.getMobile() != null) {
            candidate.setMobile(request.getMobile());
        }
        if (request.getEmail() != null) {
            candidate.setEmail(request.getEmail().trim().toLowerCase(java.util.Locale.ROOT));
        }
        if (request.getClient() != null) {
            candidate.setClient(request.getClient());
        }
        if (request.getCurrentCompany() != null) {
            candidate.setCurrentCompany(request.getCurrentCompany());
        }
        if (request.getPosition() != null) {
            candidate.setPosition(request.getPosition());
        }
        if (request.getProfile() != null) {
            candidate.setProfile(request.getProfile());
        }
        if (request.getCurrentJobLocation() != null) {
            candidate.setCurrentJobLocation(request.getCurrentJobLocation());
        }
        if (request.getPreferredJobLocation() != null) {
            candidate.setPreferredJobLocation(request.getPreferredJobLocation());
        }
        if (request.getSkills() != null) {
            candidate.setSkills(request.getSkills());
        }
        if (request.getQualifications() != null) {
            candidate.setQualifications(request.getQualifications());
        }
        if (request.getExperience() != null) {
            candidate.setExperience(request.getExperience());
        }
        if (request.getRelevantExperience() != null) {
            candidate.setRelevantExperience(request.getRelevantExperience());
        }
        if (request.getCurrentCtc() != null) {
            candidate.setCurrentCtc(request.getCurrentCtc());
        }
        if (request.getExpectedCtc() != null) {
            candidate.setExpectedCtc(request.getExpectedCtc());
        }
        if (request.getNoticePeriod() != null) {
            candidate.setNoticePeriod(request.getNoticePeriod());
        }
        if (request.getLastWorkingDate() != null) {
            candidate.setLastWorkingDate(request.getLastWorkingDate());
        }
        if (request.getBuyout() != null) {
            candidate.setBuyout(request.getBuyout());
        }
        if (request.getHoldingOffer() != null) {
            candidate.setHoldingOffer(request.getHoldingOffer());
        }
        if (request.getRecruiter() != null) {
            candidate.setRecruiter(request.getRecruiter());
        }
        if (request.getManagement() != null) {
            candidate.setManagement(request.getManagement());
        }
        if (request.getReasonForJobChange() != null) {
            candidate.setReasonForJobChange(request.getReasonForJobChange());
        }
        if (request.getRemarks() != null) {
            candidate.setRemarks(request.getRemarks());
        }
        if (request.getComments() != null) {
            candidate.setComments(request.getComments());
        }
        if (request.getLinkedinUrl() != null) {
            candidate.setLinkedinUrl(request.getLinkedinUrl());
        }
        if (request.getServingNoticePeriod() != null) {
            candidate.setServingNoticePeriod(request.getServingNoticePeriod());
        }
        if (request.getPeriodOfNotice() != null) {
            candidate.setPeriodOfNotice(request.getPeriodOfNotice());
        }
        if (request.getReference() != null) {
            candidate.setReference(request.getReference());
        }
        if (request.getReferenceName() != null) {
            candidate.setReferenceName(request.getReferenceName());
        }
        if (request.getReferencePosition() != null) {
            candidate.setReferencePosition(request.getReferencePosition());
        }
        if (request.getReferenceInformation() != null) {
            candidate.setReferenceInformation(request.getReferenceInformation());
        }
        if (request.getFirstName() != null) {
            candidate.setFirstName(request.getFirstName());
        }
        if (request.getLastName() != null) {
            candidate.setLastName(request.getLastName());
        }
        if (request.getAddress() != null) {
            candidate.setAddress(request.getAddress());
        }
        if (request.getCountry() != null) {
            candidate.setCountry(request.getCountry());
        }
        if (request.getState() != null) {
            candidate.setState(request.getState());
        }
        if (request.getCity() != null) {
            candidate.setCity(request.getCity());
        }
        if (request.getWorkAuthorization() != null) {
            candidate.setWorkAuthorization(request.getWorkAuthorization());
        }

        if (request.getTotalOffers() != null || request.getHighestPackage() != null) {
            applyOfferFields(
                    candidate,
                    request.getTotalOffers(),
                    request.getHighestPackage()
            );
        }
    }

    public void applyOfferFields(
            Candidate candidate,
            String totalOffers,
            String highestPackage
    ) {
        if (totalOffers != null) {
            String value = totalOffers.trim();
            candidate.setTotal(
                    value.isEmpty() ? 0 : Integer.parseInt(value)
            );
        }

        if (highestPackage != null) {
            String value = highestPackage.trim();
            candidate.setPackageInLpa(
                    value.isEmpty() ? 0.0 : Double.parseDouble(value)
            );
        }
    }
}
