package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.AuthServiceClient;
import com.handigital.talenthiring.applicationservice.client.CandidateQueueRow;
import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.dto.PagedResponse;
import com.handigital.talenthiring.applicationservice.dto.QueueItemResponse;
import com.handigital.talenthiring.applicationservice.dto.QueueSummaryResponse;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.exception.QueueNotFoundException;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import com.handigital.talenthiring.applicationservice.security.CurrentRequestTokenResolver;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Work queues — a port of the Python reference's
 * {@code CandidateService.queue_summary}/{@code queue_candidates} and their
 * {@code _queue_scope}/{@code _queue_job_scope} rules.
 *
 * Every query stays inside the caller's JWT tenant. Inside it, and ONLY for
 * the queue endpoints (Python never scoped the plain candidate list, detail,
 * edit, status, transfer or bulk paths):
 * <ul>
 *   <li>{@code RECRUITER} — applications whose candidate's stored
 *       {@code recruiter} equals the caller's display name (Python
 *       {@code Candidate.recruiter == actor.name}). A blank name applies no
 *       filter, as Python's {@code if recruiter:} did.</li>
 *   <li>{@code HIRING_MANAGER} — applications whose job has no hiring manager
 *       or is assigned to the caller (Python
 *       {@code hiring_manager IS NULL OR hiring_manager == actor.username}).
 *       Java jobs store the hiring manager as a user ID, so the comparison is
 *       on the caller's user ID — the same person. An application whose job
 *       no longer resolves is excluded, as Python's {@code job_id IN (...)}
 *       subquery excluded it.</li>
 *   <li>every other role — unscoped within the tenant.</li>
 * </ul>
 * The role names are compared exactly, as Python's {@code user_type ==} checks
 * did, against Auth Service's canonical uppercase built-in role names.
 */
@Service
@Transactional(readOnly = true)
public class WorkQueueService {

    static final String RECRUITER = "RECRUITER";
    static final String HIRING_MANAGER = "HIRING_MANAGER";
    static final int MAX_PAGE_SIZE = 100;

    private final ApplicationRepository applicationRepository;
    private final CandidateServiceClient candidateServiceClient;
    private final JobServiceClient jobServiceClient;
    private final AuthServiceClient authServiceClient;
    private final CurrentRequestTokenResolver tokenResolver;

    public WorkQueueService(ApplicationRepository applicationRepository,
                            CandidateServiceClient candidateServiceClient,
                            JobServiceClient jobServiceClient,
                            AuthServiceClient authServiceClient,
                            CurrentRequestTokenResolver tokenResolver) {
        this.applicationRepository = applicationRepository;
        this.candidateServiceClient = candidateServiceClient;
        this.jobServiceClient = jobServiceClient;
        this.authServiceClient = authServiceClient;
        this.tokenResolver = tokenResolver;
    }

    /** Every queue the caller's role owns, with a count. */
    public List<QueueSummaryResponse> summary() {
        AuthenticatedUser actor = currentUser();
        List<WorkQueue> owned = WorkQueue.queuesFor(actor.permissions());
        if (owned.isEmpty()) {
            return List.of();
        }

        Set<ApplicationStatus> wanted = owned.stream()
                .flatMap(queue -> queue.statuses().stream())
                .collect(Collectors.toSet());
        Map<String, Long> countByStatus = scopedApplications(actor, wanted).stream()
                .collect(Collectors.groupingBy(Application::getStatus, Collectors.counting()));

        return owned.stream()
                .map(queue -> new QueueSummaryResponse(
                        queue.key(),
                        queue.label(),
                        queue.description(),
                        queue.blocking(),
                        queue.statuses().stream()
                                .mapToLong(status -> countByStatus.getOrDefault(status.name(), 0L))
                                .sum()))
                .toList();
    }

    /** One page of a queue the caller's role owns, newest first. */
    public PagedResponse<QueueItemResponse> list(String key, int page, int size) {
        if (page < 1) {
            throw new IllegalArgumentException("page must be greater than or equal to 1");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }

        AuthenticatedUser actor = currentUser();
        WorkQueue queue = WorkQueue.find(key, actor.permissions())
                .orElseThrow(() -> new QueueNotFoundException(key));

        List<Application> matching = scopedApplications(actor, queue.statuses()).stream()
                .sorted(Comparator.comparing(Application::getCreatedAt,
                                Comparator.nullsLast(Comparator.<java.time.OffsetDateTime>naturalOrder()))
                        .reversed()
                        .thenComparing(application -> application.getId().toString()))
                .toList();

        int from = Math.min((page - 1) * size, matching.size());
        int to = Math.min(from + size, matching.size());
        List<Application> pageRows = matching.subList(from, to);

        Map<Integer, CandidateQueueRow> candidates = candidateServiceClient
                .findByIds(pageRows.stream().map(Application::getCandidateId).distinct().toList(), bearer())
                .stream()
                .filter(row -> row.id() != null)
                .collect(Collectors.toMap(CandidateQueueRow::id, Function.identity(), (a, b) -> a));

        List<QueueItemResponse> items = pageRows.stream()
                .map(application -> toItem(application, candidates.get(application.getCandidateId())))
                .toList();

        long total = matching.size();
        int pages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        return new PagedResponse<>(items, total, page, size, pages);
    }

    private List<Application> scopedApplications(AuthenticatedUser actor, Set<ApplicationStatus> statuses) {
        List<String> statusNames = statuses.stream().map(Enum::name).toList();
        List<Application> inTenant =
                applicationRepository.findAllByTenantIdAndStatusIn(tenantOf(actor), statusNames);

        if (RECRUITER.equals(actor.userType())) {
            return scopeToRecruiter(inTenant);
        }
        if (HIRING_MANAGER.equals(actor.userType())) {
            return scopeToHiringManager(inTenant, actor.userId());
        }
        return inTenant;
    }

    private List<Application> scopeToRecruiter(List<Application> applications) {
        if (applications.isEmpty()) {
            return applications;
        }
        Optional<String> name = authServiceClient.currentUserName(bearer());
        if (name.isEmpty() || name.get().isBlank()) {
            return applications;
        }
        Set<Integer> owned = candidateServiceClient.findByRecruiter(name.get(), bearer()).stream()
                .map(CandidateQueueRow::id)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return applications.stream()
                .filter(application -> owned.contains(application.getCandidateId()))
                .toList();
    }

    private List<Application> scopeToHiringManager(List<Application> applications, Integer userId) {
        Map<UUID, Boolean> visibleByJob = new HashMap<>();
        Set<UUID> jobIds = new HashSet<>();
        applications.forEach(application -> jobIds.add(application.getJobId()));
        for (UUID jobId : jobIds) {
            Optional<JobSummary> job = jobServiceClient.findJob(jobId, bearer());
            visibleByJob.put(jobId, job
                    .map(found -> found.hiringManagerUserId() == null
                            || found.hiringManagerUserId().equals(userId))
                    .orElse(false));
        }
        return applications.stream()
                .filter(application -> visibleByJob.getOrDefault(application.getJobId(), false))
                .toList();
    }

    private static QueueItemResponse toItem(Application application, CandidateQueueRow candidate) {
        return new QueueItemResponse(
                application.getId(),
                application.getCandidateId(),
                application.getJobId(),
                application.getJobTitle(),
                application.getStatus(),
                candidate != null ? candidate.name() : application.getCandidateName(),
                candidate != null ? candidate.position() : null,
                candidate != null ? candidate.client() : null,
                candidate != null ? candidate.recruiter() : null);
    }

    private AuthenticatedUser currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new IllegalStateException("Authenticated user is required");
        }
        return user;
    }

    private static String tenantOf(AuthenticatedUser actor) {
        if (actor.tenantId() == null || actor.tenantId().isBlank()) {
            throw new IllegalStateException("Authenticated user has no tenant");
        }
        return actor.tenantId();
    }

    private String bearer() {
        return tokenResolver.currentBearerToken()
                .orElseThrow(() -> new IllegalStateException(
                        "No forwardable access token found on the current request"));
    }
}
