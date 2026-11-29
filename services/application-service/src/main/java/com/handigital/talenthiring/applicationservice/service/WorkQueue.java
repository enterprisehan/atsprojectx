package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.Action;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatusTransition.Permission;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Role-based work queues over the application pipeline — a port of the Python
 * reference's {@code app/domain/queues.py}.
 *
 * A queue is a named set of statuses plus the permission that makes it
 * somebody's work. Both halves come from {@link ApplicationStatusTransition}:
 * the statuses are the sources of the actions that clear the queue, and the
 * permission is the one those actions require. Deriving the statuses from the
 * graph (rather than listing them) keeps a queue from showing work nobody can
 * act on when a transition changes.
 *
 * Queues are a view: no state, no column, no write path.
 */
public record WorkQueue(
        String key,
        String label,
        String description,
        Set<ApplicationStatus> statuses,
        Permission permission,
        boolean blocking,
        int order
) {

    public static final List<WorkQueue> QUEUES = List.of(
            // --- Recruiter ---
            queue("screening", "Pending Screening",
                    "New applications waiting on a recruiter's screening decision.",
                    Permission.CAND_SCREEN, true, 10,
                    Action.SCREENING_SELECT),
            queue("ready_for_hm", "Ready for Hiring Manager",
                    "Shortlisted and waiting to be handed over.",
                    Permission.CAND_SCREEN, true, 20,
                    Action.HM_SEND),
            // --- Hiring manager ---
            queue("hm_review", "Pending Your Approval",
                    "Candidates blocked on a hiring-manager decision.",
                    Permission.CAND_HM_REVIEW, true, 30,
                    Action.HM_APPROVE),
            // --- Interviewer ---
            queue("interviews_assigned", "Interviews Assigned",
                    "Scheduled rounds awaiting your feedback.",
                    Permission.INTERVIEW_FEEDBACK, true, 40,
                    Action.L1_FEEDBACK, Action.L2_FEEDBACK),
            queue("feedback_pending", "Feedback to Finalise",
                    "Feedback recorded; select or reject to close the round.",
                    Permission.INTERVIEW_FEEDBACK, true, 50,
                    Action.L1_SELECT, Action.L2_SELECT),
            queue("interview_scheduling", "Interviews to Schedule",
                    "Cleared a round and waiting for the next one to be booked.",
                    Permission.INTERVIEW_SCHEDULE, true, 60,
                    Action.L1_SCHEDULE, Action.L2_SCHEDULE, Action.HR_SCHEDULE, Action.MANAGERIAL_SCHEDULE),
            // --- HR / offers ---
            queue("negotiation", "In Negotiation",
                    "Cleared the panel; terms under discussion.",
                    Permission.CAND_NEGOTIATE, true, 70,
                    Action.NEGOTIATION_START, Action.SELECTION_CONFIRM),
            queue("offers", "Offers Outstanding",
                    "Selected candidates awaiting an offer outcome.",
                    Permission.OFFER_MANAGE, false, 80,
                    Action.OFFER_REJECT, Action.OFFER_DECLINE),
            // --- Everyone with pipeline access ---
            queue("parked", "On Hold",
                    "Parked candidates. Resume or drop them.",
                    Permission.CAND_MOVE, false, 90,
                    Action.RESUME)
    );

    public WorkQueue {
        statuses = Set.copyOf(statuses);
    }

    /** The queues the caller's permissions own, in pipeline order (Python {@code queues_for}). */
    public static List<WorkQueue> queuesFor(Collection<String> permissions) {
        return QUEUES.stream()
                .filter(queue -> permissions != null && permissions.contains(queue.permission().getValue()))
                .sorted(Comparator.comparingInt(WorkQueue::order).thenComparing(WorkQueue::label))
                .toList();
    }

    /**
     * One queue by key, or empty when the key is unknown OR the caller does not
     * own it — callers answer both with the same 404 so the endpoint does not
     * reveal which queues other roles have (Python {@code queues.get}).
     */
    public static Optional<WorkQueue> find(String key, Collection<String> permissions) {
        return queuesFor(permissions).stream()
                .filter(queue -> queue.key().equals(key))
                .findFirst();
    }

    /** Every problem with a queue definition against the transition graph (Python {@code validate}). */
    public static List<String> validate() {
        List<String> problems = new ArrayList<>();
        for (WorkQueue queue : QUEUES) {
            if (queue.statuses().isEmpty()) {
                problems.add(queue.key() + ": no statuses");
            }
            for (ApplicationStatus status : queue.statuses()) {
                boolean clearable = false;
                for (Action action : Action.values()) {
                    clearable |= ApplicationStatusTransition.find(status, action)
                            .filter(rule -> rule.permission() == queue.permission())
                            .isPresent();
                }
                if (!clearable) {
                    problems.add(queue.key() + ": status " + status
                            + " has no transition requiring " + queue.permission().getValue());
                }
            }
        }
        return problems;
    }

    private static WorkQueue queue(String key, String label, String description, Permission permission,
                                   boolean blocking, int order, Action... clearedBy) {
        return new WorkQueue(key, label, description, sourcesOf(clearedBy), permission, blocking, order);
    }

    /** The statuses from which any of {@code actions} can be performed. */
    private static Set<ApplicationStatus> sourcesOf(Action... actions) {
        Set<ApplicationStatus> sources = EnumSet.noneOf(ApplicationStatus.class);
        for (Action action : actions) {
            for (ApplicationStatus status : ApplicationStatus.values()) {
                if (ApplicationStatusTransition.find(status, action).isPresent()) {
                    sources.add(status);
                }
            }
        }
        return sources;
    }
}
