package com.handigital.talenthiring.jobservice.mapper;

import com.handigital.talenthiring.jobservice.dto.*;
import com.handigital.talenthiring.jobservice.entity.*;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

@Component
public class JobMapper {

    /**
     * V19 freelancer engagement. Setter-injected so the mapper can still be
     * constructed on its own (unit tests); without it no engagement is mapped.
     */
    private com.handigital.talenthiring.jobservice.service.JobEngagementService engagementService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEngagementService(com.handigital.talenthiring.jobservice.service.JobEngagementService engagementService) {
        this.engagementService = engagementService;
    }

    public Job toEntity(CreateJobRequest request, String tenantId, Integer createdByUserId) {
        Job job = new Job(
                tenantId,
                request.getTitle(),
                request.getDescription(),
                request.getEmploymentType(),
                request.getWorkMode(),
                request.getNumberOfPositions(),
                request.getHiringManagerUserId(),
                createdByUserId
        );
        job.setLocation(request.getLocation());
        job.setDepartment(request.getDepartment());
        job.setClient(request.getClient());
        job.setMinExperienceYears(request.getMinExperienceYears());
        job.setMaxExperienceYears(request.getMaxExperienceYears());
        job.setMinSalary(request.getMinSalary());
        job.setMaxSalary(request.getMaxSalary());
        job.setCurrency(request.getCurrency());
        job.setShiftTimings(request.getShiftTimings());
        job.setNoticePeriod(request.getNoticePeriod());
        job.setContractDurationMonths(request.getContractDurationMonths());
        job.setJobDuration(request.getJobDuration());
        job.setResponsibilities(request.getResponsibilities());
        job.setMustHave(request.getMustHave());
        job.setNiceToHave(request.getNiceToHave());
        job.setApplicationQuestions(request.getApplicationQuestions());
        job.setJdDocumentId(request.getJdDocumentId());
        applySkills(job, request.getRequiredSkills(), request.getPreferredSkills());
        applyInterviewRounds(job, request.getInterviewRounds());
        return job;
    }

    public void applyUpdate(Job job, UpdateJobRequest request, Integer updatedByUserId) {
        job.setTitle(request.getTitle());
        job.setDescription(request.getDescription());
        job.setEmploymentType(request.getEmploymentType());
        job.setWorkMode(request.getWorkMode());
        job.setLocation(request.getLocation());
        job.setDepartment(request.getDepartment());
        if (request.getClient() != null) {
            // Partial-update field: unlike every other field applied in this
            // method, a null client here means "leave it unchanged", not
            // "clear it" — see UpdateJobRequest.getClient()'s javadoc.
            job.setClient(request.getClient());
        }
        job.setMinExperienceYears(request.getMinExperienceYears());
        job.setMaxExperienceYears(request.getMaxExperienceYears());
        job.setMinSalary(request.getMinSalary());
        job.setMaxSalary(request.getMaxSalary());
        job.setCurrency(request.getCurrency());
        job.setShiftTimings(request.getShiftTimings());
        job.setNoticePeriod(request.getNoticePeriod());
        job.setContractDurationMonths(request.getContractDurationMonths());
        job.setJobDuration(request.getJobDuration());
        job.setNumberOfPositions(request.getNumberOfPositions());
        job.setHiringManagerUserId(request.getHiringManagerUserId());
        job.setResponsibilities(request.getResponsibilities());
        job.setMustHave(request.getMustHave());
        job.setNiceToHave(request.getNiceToHave());
        job.setApplicationQuestions(request.getApplicationQuestions());
        // jdDocumentId is deliberately NOT set here — JobService owns JD
        // document handling (inline-base64 upload, reference validation,
        // and safe old-document replacement), all of which need a real
        // Document Service round trip the mapper has no access to.
        job.setUpdatedByUserId(updatedByUserId);
    }

    public void applySkills(Job job, List<String> requiredSkills, List<String> preferredSkills) {
        requiredSkills.forEach(skill -> job.addRequirement(RequirementType.REQUIRED, skill));
        preferredSkills.forEach(skill -> job.addRequirement(RequirementType.PREFERRED, skill));
    }

    public void applyInterviewRounds(Job job, List<String> roundNames) {
        int sequence = 1;
        for (String roundName : roundNames) {
            job.addInterviewRound(roundName, sequence++);
        }
    }

    public JobResponse toResponse(Job job) {
        JobResponse response = new JobResponse();
        response.setId(job.getId());
        response.setTenantId(job.getTenantId());
        response.setTitle(job.getTitle());
        response.setDescription(job.getDescription());
        response.setStatus(job.getStatus());
        response.setEmploymentType(job.getEmploymentType());
        response.setWorkMode(job.getWorkMode());
        response.setLocation(job.getLocation());
        response.setDepartment(job.getDepartment());
        response.setClient(job.getClient());
        response.setMinExperienceYears(job.getMinExperienceYears());
        response.setMaxExperienceYears(job.getMaxExperienceYears());
        response.setMinSalary(job.getMinSalary());
        response.setMaxSalary(job.getMaxSalary());
        response.setCurrency(job.getCurrency());
        response.setShiftTimings(job.getShiftTimings());
        response.setNoticePeriod(job.getNoticePeriod());
        response.setContractDurationMonths(job.getContractDurationMonths());
        response.setJobDuration(job.getJobDuration());
        response.setNumberOfPositions(job.getNumberOfPositions());
        response.setHiringManagerUserId(job.getHiringManagerUserId());
        response.setResponsibilities(job.getResponsibilities());
        response.setMustHave(job.getMustHave());
        response.setNiceToHave(job.getNiceToHave());
        response.setApprovalNotes(job.getApprovalNotes());
        response.setJdDocumentId(job.getJdDocumentId());
        response.setApplicationQuestions(job.getApplicationQuestions());
        response.setCreatedByUserId(job.getCreatedByUserId());
        response.setUpdatedByUserId(job.getUpdatedByUserId());
        response.setActivatedAt(job.getActivatedAt());
        response.setClosedAt(job.getClosedAt());
        response.setCreatedAt(job.getCreatedAt());
        response.setUpdatedAt(job.getUpdatedAt());
        response.setRequiredSkills(skillsOfType(job, RequirementType.REQUIRED));
        response.setPreferredSkills(skillsOfType(job, RequirementType.PREFERRED));
        response.setInterviewRounds(job.getInterviewRounds().stream()
                .sorted((a, b) -> Integer.compare(a.getSequenceOrder(), b.getSequenceOrder()))
                .map(JobInterviewRoundConfiguration::getRoundName)
                .toList());
        if (engagementService != null) {
            response.setEngagement(engagementService.toResponse(job));
        }
        return response;
    }

    private List<String> splitSkills(String commaJoined) {
        if (commaJoined == null || commaJoined.isBlank()) {
            return List.of();
        }
        return Arrays.stream(commaJoined.split(","))
                .map(String::trim)
                .filter(skill -> !skill.isEmpty())
                .toList();
    }

    private List<String> skillsOfType(Job job, RequirementType type) {
        return job.getRequirements().stream()
                .filter(requirement -> requirement.getRequirementType() == type)
                .map(JobRequirement::getSkillName)
                .toList();
    }

    public JobRecruiterResponse toRecruiterResponse(JobRecruiter recruiter) {
        JobRecruiterResponse response = new JobRecruiterResponse();
        response.setId(recruiter.getId());
        response.setJobId(recruiter.getJobId());
        response.setRecruiterUserId(recruiter.getRecruiterUserId());
        response.setAssignedByUserId(recruiter.getAssignedByUserId());
        response.setAssignedAt(recruiter.getAssignedAt());
        return response;
    }

    public JobVersionResponse toVersionResponse(JobVersion version) {
        JobVersionResponse response = new JobVersionResponse();
        response.setId(version.getId());
        response.setJobId(version.getJobId());
        response.setVersionNumber(version.getVersionNumber());
        response.setTitle(version.getTitle());
        response.setDescription(version.getDescription());
        response.setEmploymentType(version.getEmploymentType());
        response.setWorkMode(version.getWorkMode());
        response.setLocation(version.getLocation());
        response.setMinExperienceYears(version.getMinExperienceYears());
        response.setMaxExperienceYears(version.getMaxExperienceYears());
        response.setMinSalary(version.getMinSalary());
        response.setMaxSalary(version.getMaxSalary());
        response.setCurrency(version.getCurrency());
        response.setNumberOfPositions(version.getNumberOfPositions());
        response.setDepartment(version.getDepartment());
        response.setClient(version.getClient());
        response.setShiftTimings(version.getShiftTimings());
        response.setNoticePeriod(version.getNoticePeriod());
        response.setContractDurationMonths(version.getContractDurationMonths());
        response.setJobDuration(version.getJobDuration());
        response.setResponsibilities(version.getResponsibilities());
        response.setMustHave(version.getMustHave());
        response.setNiceToHave(version.getNiceToHave());
        response.setRequiredSkills(splitSkills(version.getRequiredSkills()));
        response.setPreferredSkills(splitSkills(version.getPreferredSkills()));
        response.setChangeReason(version.getChangeReason());
        response.setEngagement(version.getEngagementSnapshot());
        response.setCreatedByUserId(version.getCreatedByUserId());
        response.setCreatedAt(version.getCreatedAt());
        return response;
    }

    public JobApprovalHistoryResponse toApprovalHistoryResponse(JobApprovalHistory history) {
        JobApprovalHistoryResponse response = new JobApprovalHistoryResponse();
        response.setId(history.getId());
        response.setJobId(history.getJobId());
        response.setAction(history.getAction());
        response.setPreviousStatus(history.getPreviousStatus());
        response.setNewStatus(history.getNewStatus());
        response.setNotes(history.getNotes());
        response.setActedByUserId(history.getActedByUserId());
        response.setActedAt(history.getActedAt());
        return response;
    }

    public JobVersion snapshotVersion(Job job, Integer versionNumber, String changeReason, Integer createdByUserId) {
        String requiredSkillsSnapshot = String.join(", ", skillsOfType(job, RequirementType.REQUIRED));
        String preferredSkillsSnapshot = String.join(", ", skillsOfType(job, RequirementType.PREFERRED));
        JobVersion version = new JobVersion(
                job.getTenantId(),
                job.getId(),
                versionNumber,
                job.getTitle(),
                job.getDescription(),
                job.getEmploymentType(),
                job.getWorkMode(),
                job.getLocation(),
                job.getMinExperienceYears(),
                job.getMaxExperienceYears(),
                job.getMinSalary(),
                job.getMaxSalary(),
                job.getCurrency(),
                job.getNumberOfPositions(),
                job.getDepartment(),
                job.getClient(),
                job.getShiftTimings(),
                job.getNoticePeriod(),
                job.getContractDurationMonths(),
                job.getJobDuration(),
                job.getResponsibilities(),
                job.getMustHave(),
                job.getNiceToHave(),
                requiredSkillsSnapshot.isBlank() ? null : requiredSkillsSnapshot,
                preferredSkillsSnapshot.isBlank() ? null : preferredSkillsSnapshot,
                changeReason,
                createdByUserId
        );
        if (engagementService != null) {
            version.setEngagementSnapshot(engagementService.snapshot(job));
        }
        return version;
    }
}
