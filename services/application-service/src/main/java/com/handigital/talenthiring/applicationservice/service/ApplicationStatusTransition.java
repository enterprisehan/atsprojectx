package com.handigital.talenthiring.applicationservice.service;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Defines the application workflow transition rules.
 *
 * This class mirrors the transition/action model from the original
 * Python talent-hiring application.
 *
 * Responsibilities:
 * - Define valid status transitions.
 * - Define workflow actions.
 * - Define required permission groups.
 * - Define whether a reason is required.
 *
 * Authorization itself will be implemented later in the security/service
 * layer. This class only describes the workflow rules.
 */
public final class ApplicationStatusTransition {

    /**
     * Workflow actions.
     */
    public enum Action {

        SCREENING_SELECT("screening.select"),
        SCREENING_REJECT("screening.reject"),

        HM_SEND("hm.send"),
        HM_APPROVE("hm.approve"),
        HM_REJECT("hm.reject"),
        HM_RETURN("hm.return"),

        L1_SCHEDULE("l1.schedule"),
        L1_FEEDBACK("l1.feedback"),
        L1_SELECT("l1.select"),
        L1_REJECT("l1.reject"),

        L2_SCHEDULE("l2.schedule"),
        L2_FEEDBACK("l2.feedback"),
        L2_SELECT("l2.select"),
        L2_REJECT("l2.reject"),

        HR_SCHEDULE("hr.schedule"),
        MANAGERIAL_SCHEDULE("managerial.schedule"),

        NEGOTIATION_START("negotiation.start"),
        SELECTION_CONFIRM("selection.confirm"),

        OFFER_REJECT("offer.reject"),
        OFFER_DECLINE("offer.decline"),

        /**
         * SYSTEM-ONLY: the candidate accepted the offer in Offer Service.
         * Registered in SYSTEM_RULES, never in RULES, so no staff path
         * (action, status, bulk, available-actions, work queues) can see it.
         */
        OFFER_ACCEPT("offer.accept"),

        /**
         * SYSTEM-ONLY: staff sent the candidate a rate card in Offer Service
         * (Batch 3). Registered in SYSTEM_RULES only, like OFFER_ACCEPT.
         */
        RATE_CARD_SEND("ratecard.send"),

        /**
         * SYSTEM-ONLY: the candidate accepted the rate card in Offer Service
         * (Batch 3). Registered in SYSTEM_RULES only, like OFFER_ACCEPT.
         */
        RATE_CARD_ACCEPT("ratecard.accept"),

        CANDIDATE_RESCHEDULE("interview.candidate_reschedule"),
        PANEL_RESCHEDULE("interview.panel_reschedule"),
        NO_SHOW("interview.no_show"),
        CANDIDATE_NO_SHOW("interview.candidate_no_show"),

        HOLD("pipeline.hold"),
        CANDIDATE_HOLD("pipeline.candidate_hold"),
        DROP("pipeline.drop"),
        DUPLICATE("pipeline.duplicate"),

        RESUME("pipeline.resume");

        private final String value;

        Action(String value) {
            this.value = value;
        }

        public String getValue() {
            return value;
        }

        public static Optional<Action> fromValue(String value) {
            if (value == null || value.isBlank()) {
                return Optional.empty();
            }

            for (Action action : values()) {
                if (action.value.equalsIgnoreCase(value.trim())) {
                    return Optional.of(action);
                }
            }

            return Optional.empty();
        }
    }

    /**
     * Permission groups from the original Python workflow.
     *
     * CRITICAL: {@link #getValue()} — not {@code name()} — is the canonical
     * permission string, and it MUST match auth-service's {@code Perm}
     * constants exactly (dot-lowercase, e.g. {@code candidate.screen}).
     * {@code name()} would instead yield {@code CAND_SCREEN}, which never
     * appears in a real Auth Service JWT's {@code permissions} claim — that
     * mismatch previously made every gated transition 403 unconditionally,
     * for every user, regardless of role. Do not reintroduce a second
     * permission-naming convention; if a new permission is ever needed here,
     * copy its exact string from auth-service's {@code Perm} class.
     */
    public enum Permission {

        CAND_SCREEN("candidate.screen"),
        CAND_HM_REVIEW("candidate.hm_review"),
        INTERVIEW_FEEDBACK("interview.feedback"),
        INTERVIEW_SCHEDULE("interview.schedule"),
        CAND_NEGOTIATE("candidate.negotiate"),
        OFFER_MANAGE("offer.manage"),
        CAND_MOVE("candidate.move");

        private final String value;

        Permission(String value) {
            this.value = value;
        }

        /** The canonical, dot-lowercase permission string issued by auth-service. */
        public String getValue() {
            return value;
        }
    }

    /**
     * Immutable workflow transition definition.
     */
    public record TransitionRule(
            ApplicationStatus from,
            ApplicationStatus to,
            Action action,
            Permission permission,
            boolean reasonRequired
    ) {
    }

    /**
     * Legacy source -> target transition map.
     *
     * Existing ApplicationService uses this map through isAllowed().
     */
    private static final Map<ApplicationStatus, Set<ApplicationStatus>>
            ALLOWED_TRANSITIONS =
            new EnumMap<>(ApplicationStatus.class);

    /**
     * Action -> transition rules.
     *
     * HashSet is used because TransitionRule is a record, not an enum.
     */
    private static final Map<Action, Set<TransitionRule>> RULES =
            new EnumMap<>(Action.class);

    /**
     * Transitions only a trusted internal caller may apply (e.g. Offer
     * Service reporting the candidate's own answer). Deliberately kept out
     * of RULES and ALLOWED_TRANSITIONS: find(), isAllowed() and everything
     * built on them stay staff-only. A system rule has no staff permission.
     */
    private static final Map<Action, Set<TransitionRule>> SYSTEM_RULES =
            new EnumMap<>(Action.class);

    static {
        // offer.accept — Offer Service owns acceptance; the pipeline follows it.
        addSystemRule(ApplicationStatus.SELECTED, ApplicationStatus.OFFER_ACCEPTED, Action.OFFER_ACCEPT);
        addSystemRule(ApplicationStatus.NEGOTIATION, ApplicationStatus.OFFER_ACCEPTED, Action.OFFER_ACCEPT);

        // Rate-card milestones (Batch 3) — Offer Service owns the card; the pipeline follows it.
        addSystemRule(ApplicationStatus.OFFER_ACCEPTED, ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_SEND);
        // Freelancer hiring (Spec v1.0): a FREELANCER job's hire takes a rate card
        // raised on the application with no offer, so the send follows the offer stage.
        addSystemRule(ApplicationStatus.SELECTED, ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_SEND);
        addSystemRule(ApplicationStatus.NEGOTIATION, ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_SEND);
        addSystemRule(ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED, Action.RATE_CARD_ACCEPT);

        // Interview Service reports a closed panel (P1 Part B). These mirror the
        // l1.feedback and l2.feedback entries in RULES exactly. Those entries stay
        // because the work queues read them; ApplicationService refuses them to users.
        addSystemRule(ApplicationStatus.L1_SCHEDULE, ApplicationStatus.L1_FEEDBACK, Action.L1_FEEDBACK);
        addSystemRule(ApplicationStatus.CANDIDATE_RESCHEDULE, ApplicationStatus.L1_FEEDBACK, Action.L1_FEEDBACK);
        addSystemRule(ApplicationStatus.PANEL_RESCHEDULE, ApplicationStatus.L1_FEEDBACK, Action.L1_FEEDBACK);
        addSystemRule(ApplicationStatus.L2_SCHEDULE, ApplicationStatus.L2_FEEDBACK, Action.L2_FEEDBACK);
    }

    static {

        /*
         * ================================================================
         * RECRUITER SCREENING
         * ================================================================
         */

        // screening.select
        addRule(
                ApplicationStatus.SCREENING,
                ApplicationStatus.SCREENING_SELECTED,
                Action.SCREENING_SELECT,
                Permission.CAND_SCREEN,
                false
        );

        addRule(
                ApplicationStatus.HOLD,
                ApplicationStatus.SCREENING_SELECTED,
                Action.SCREENING_SELECT,
                Permission.CAND_SCREEN,
                false
        );

        addRule(
                ApplicationStatus.CANDIDATE_HOLD,
                ApplicationStatus.SCREENING_SELECTED,
                Action.SCREENING_SELECT,
                Permission.CAND_SCREEN,
                false
        );

        // screening.reject
        addRule(
                ApplicationStatus.SCREENING,
                ApplicationStatus.SCREEN_REJECTED,
                Action.SCREENING_REJECT,
                Permission.CAND_SCREEN,
                true
        );

        addRule(
                ApplicationStatus.SCREENING_SELECTED,
                ApplicationStatus.SCREEN_REJECTED,
                Action.SCREENING_REJECT,
                Permission.CAND_SCREEN,
                true
        );

        addRule(
                ApplicationStatus.HOLD,
                ApplicationStatus.SCREEN_REJECTED,
                Action.SCREENING_REJECT,
                Permission.CAND_SCREEN,
                true
        );

        addRule(
                ApplicationStatus.CANDIDATE_HOLD,
                ApplicationStatus.SCREEN_REJECTED,
                Action.SCREENING_REJECT,
                Permission.CAND_SCREEN,
                true
        );

        /*
         * ================================================================
         * HIRING MANAGER
         * ================================================================
         */

        // hm.send
        addRule(
                ApplicationStatus.JD_CONFIRMED,
                ApplicationStatus.HIRING_MANAGER_REVIEW,
                Action.HM_SEND,
                Permission.CAND_SCREEN,
                false
        );

        // hm.approve
        addRule(
                ApplicationStatus.HIRING_MANAGER_REVIEW,
                ApplicationStatus.INTERVIEW_READY,
                Action.HM_APPROVE,
                Permission.CAND_HM_REVIEW,
                false
        );

        // hm.reject
        addRule(
                ApplicationStatus.HIRING_MANAGER_REVIEW,
                ApplicationStatus.SCREEN_REJECTED,
                Action.HM_REJECT,
                Permission.CAND_HM_REVIEW,
                true
        );

        // hm.return
        addRule(
                ApplicationStatus.HIRING_MANAGER_REVIEW,
                ApplicationStatus.SCREENING_SELECTED,
                Action.HM_RETURN,
                Permission.CAND_HM_REVIEW,
                true
        );

        addRule(
                ApplicationStatus.INTERVIEW_READY,
                ApplicationStatus.SCREENING_SELECTED,
                Action.HM_RETURN,
                Permission.CAND_HM_REVIEW,
                true
        );

        /*
         * ================================================================
         * L1
         * ================================================================
         */

        // l1.schedule
        addRule(
                ApplicationStatus.INTERVIEW_READY,
                ApplicationStatus.L1_SCHEDULE,
                Action.L1_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        addRule(
                ApplicationStatus.CANDIDATE_RESCHEDULE,
                ApplicationStatus.L1_SCHEDULE,
                Action.L1_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        addRule(
                ApplicationStatus.PANEL_RESCHEDULE,
                ApplicationStatus.L1_SCHEDULE,
                Action.L1_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        // l1.feedback
        addRule(
                ApplicationStatus.L1_SCHEDULE,
                ApplicationStatus.L1_FEEDBACK,
                Action.L1_FEEDBACK,
                Permission.INTERVIEW_FEEDBACK,
                false
        );

        addRule(
                ApplicationStatus.CANDIDATE_RESCHEDULE,
                ApplicationStatus.L1_FEEDBACK,
                Action.L1_FEEDBACK,
                Permission.INTERVIEW_FEEDBACK,
                false
        );

        addRule(
                ApplicationStatus.PANEL_RESCHEDULE,
                ApplicationStatus.L1_FEEDBACK,
                Action.L1_FEEDBACK,
                Permission.INTERVIEW_FEEDBACK,
                false
        );

        // l1.select
        addRule(
                ApplicationStatus.L1_FEEDBACK,
                ApplicationStatus.L1_SELECTED,
                Action.L1_SELECT,
                Permission.INTERVIEW_FEEDBACK,
                false
        );

        // l1.reject
        addRule(
                ApplicationStatus.L1_FEEDBACK,
                ApplicationStatus.L1_REJECTED,
                Action.L1_REJECT,
                Permission.INTERVIEW_FEEDBACK,
                true
        );

        /*
         * ================================================================
         * L2
         * ================================================================
         */

        // l2.schedule
        addRule(
                ApplicationStatus.L1_SELECTED,
                ApplicationStatus.L2_SCHEDULE,
                Action.L2_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        addRule(
                ApplicationStatus.CANDIDATE_RESCHEDULE,
                ApplicationStatus.L2_SCHEDULE,
                Action.L2_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        addRule(
                ApplicationStatus.PANEL_RESCHEDULE,
                ApplicationStatus.L2_SCHEDULE,
                Action.L2_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        // l2.feedback
        addRule(
                ApplicationStatus.L2_SCHEDULE,
                ApplicationStatus.L2_FEEDBACK,
                Action.L2_FEEDBACK,
                Permission.INTERVIEW_FEEDBACK,
                false
        );

        // l2.select
        addRule(
                ApplicationStatus.L2_FEEDBACK,
                ApplicationStatus.L2_SELECTED,
                Action.L2_SELECT,
                Permission.INTERVIEW_FEEDBACK,
                false
        );

        // l2.reject
        addRule(
                ApplicationStatus.L2_FEEDBACK,
                ApplicationStatus.L2_REJECTED,
                Action.L2_REJECT,
                Permission.INTERVIEW_FEEDBACK,
                true
        );

        /*
         * ================================================================
         * HR / MANAGERIAL
         * ================================================================
         */

        // hr.schedule
        addRule(
                ApplicationStatus.L2_SELECTED,
                ApplicationStatus.HR_ROUND,
                Action.HR_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        // managerial.schedule
        addRule(
                ApplicationStatus.HR_ROUND,
                ApplicationStatus.MANAGERIAL_ROUND,
                Action.MANAGERIAL_SCHEDULE,
                Permission.INTERVIEW_SCHEDULE,
                false
        );

        /*
         * ================================================================
         * NEGOTIATION / SELECTION
         * ================================================================
         */

        // negotiation.start
        addRule(
                ApplicationStatus.HR_ROUND,
                ApplicationStatus.NEGOTIATION,
                Action.NEGOTIATION_START,
                Permission.CAND_NEGOTIATE,
                false
        );

        addRule(
                ApplicationStatus.MANAGERIAL_ROUND,
                ApplicationStatus.NEGOTIATION,
                Action.NEGOTIATION_START,
                Permission.CAND_NEGOTIATE,
                false
        );

        // selection.confirm
        addRule(
                ApplicationStatus.NEGOTIATION,
                ApplicationStatus.SELECTED,
                Action.SELECTION_CONFIRM,
                Permission.CAND_NEGOTIATE,
                false
        );

        /*
         * ================================================================
         * OFFER OUTCOMES
         * ================================================================
         *
         * OFFER_ACCEPTED is intentionally NOT included.
         *
         * Offer Service owns offer acceptance.
         */

        // offer.reject
        addRule(
                ApplicationStatus.SELECTED,
                ApplicationStatus.OFFER_REJECTED,
                Action.OFFER_REJECT,
                Permission.OFFER_MANAGE,
                true
        );

        addRule(
                ApplicationStatus.NEGOTIATION,
                ApplicationStatus.OFFER_REJECTED,
                Action.OFFER_REJECT,
                Permission.OFFER_MANAGE,
                true
        );

        // offer.decline
        addRule(
                ApplicationStatus.SELECTED,
                ApplicationStatus.OFFER_DECLINED,
                Action.OFFER_DECLINE,
                Permission.OFFER_MANAGE,
                true
        );

        addRule(
                ApplicationStatus.NEGOTIATION,
                ApplicationStatus.OFFER_DECLINED,
                Action.OFFER_DECLINE,
                Permission.OFFER_MANAGE,
                true
        );

        /*
         * ================================================================
         * INTERVIEW INTERRUPTIONS
         * ================================================================
         */

        Set<ApplicationStatus> interviewStates = EnumSet.of(
                ApplicationStatus.L1_SCHEDULE,
                ApplicationStatus.L1_FEEDBACK,
                ApplicationStatus.L2_SCHEDULE,
                ApplicationStatus.L2_FEEDBACK,
                ApplicationStatus.HR_ROUND,
                ApplicationStatus.MANAGERIAL_ROUND,
                ApplicationStatus.CANDIDATE_RESCHEDULE,
                ApplicationStatus.PANEL_RESCHEDULE
        );

        // interview.candidate_reschedule
        for (ApplicationStatus status : interviewStates) {
            addRule(
                    status,
                    ApplicationStatus.CANDIDATE_RESCHEDULE,
                    Action.CANDIDATE_RESCHEDULE,
                    Permission.INTERVIEW_SCHEDULE,
                    false
            );
        }

        // interview.panel_reschedule
        for (ApplicationStatus status : interviewStates) {
            addRule(
                    status,
                    ApplicationStatus.PANEL_RESCHEDULE,
                    Action.PANEL_RESCHEDULE,
                    Permission.INTERVIEW_SCHEDULE,
                    false
            );
        }

        // interview.no_show
        for (ApplicationStatus status : interviewStates) {
            addRule(
                    status,
                    ApplicationStatus.NO_SHOW,
                    Action.NO_SHOW,
                    Permission.INTERVIEW_FEEDBACK,
                    false
            );
        }

        // interview.candidate_no_show
        for (ApplicationStatus status : interviewStates) {
            addRule(
                    status,
                    ApplicationStatus.CANDIDATE_NO_SHOW,
                    Action.CANDIDATE_NO_SHOW,
                    Permission.INTERVIEW_FEEDBACK,
                    false
            );
        }

        /*
         * ================================================================
         * ACTIVE PIPELINE STATES
         * ================================================================
         */

        Set<ApplicationStatus> activeStates = EnumSet.of(
                ApplicationStatus.SCREENING,
                ApplicationStatus.SCREENING_SELECTED,
                ApplicationStatus.JD_SHARED,
                ApplicationStatus.JD_CONFIRMED,
                ApplicationStatus.HIRING_MANAGER_REVIEW,
                ApplicationStatus.INTERVIEW_READY,
                ApplicationStatus.L1_SCHEDULE,
                ApplicationStatus.L1_FEEDBACK,
                ApplicationStatus.L1_SELECTED,
                ApplicationStatus.L2_SCHEDULE,
                ApplicationStatus.L2_FEEDBACK,
                ApplicationStatus.L2_SELECTED,
                ApplicationStatus.HR_ROUND,
                ApplicationStatus.MANAGERIAL_ROUND,
                ApplicationStatus.NEGOTIATION,
                ApplicationStatus.SELECTED,
                ApplicationStatus.CANDIDATE_RESCHEDULE,
                ApplicationStatus.PANEL_RESCHEDULE,
                ApplicationStatus.HOLD,
                ApplicationStatus.CANDIDATE_HOLD,
                ApplicationStatus.NO_SHOW,
                ApplicationStatus.CANDIDATE_NO_SHOW
        );

        /*
         * pipeline.hold
         */
        for (ApplicationStatus status : activeStates) {
            addRule(
                    status,
                    ApplicationStatus.HOLD,
                    Action.HOLD,
                    Permission.CAND_MOVE,
                    true
            );
        }

        /*
         * pipeline.candidate_hold
         */
        for (ApplicationStatus status : activeStates) {
            addRule(
                    status,
                    ApplicationStatus.CANDIDATE_HOLD,
                    Action.CANDIDATE_HOLD,
                    Permission.CAND_MOVE,
                    true
            );
        }

        /*
         * pipeline.drop
         */
        for (ApplicationStatus status : activeStates) {
            addRule(
                    status,
                    ApplicationStatus.DROP,
                    Action.DROP,
                    Permission.CAND_MOVE,
                    true
            );
        }

        /*
         * pipeline.duplicate
         */
        for (ApplicationStatus status : activeStates) {
            addRule(
                    status,
                    ApplicationStatus.DUPLICATE,
                    Action.DUPLICATE,
                    Permission.CAND_MOVE,
                    true
            );
        }

        /*
         * ================================================================
         * RESUME
         * ================================================================
         */

        addRule(
                ApplicationStatus.HOLD,
                ApplicationStatus.SCREENING,
                Action.RESUME,
                Permission.CAND_MOVE,
                false
        );

        addRule(
                ApplicationStatus.CANDIDATE_HOLD,
                ApplicationStatus.SCREENING,
                Action.RESUME,
                Permission.CAND_MOVE,
                false
        );

        addRule(
                ApplicationStatus.NO_SHOW,
                ApplicationStatus.SCREENING,
                Action.RESUME,
                Permission.CAND_MOVE,
                false
        );

        addRule(
                ApplicationStatus.CANDIDATE_NO_SHOW,
                ApplicationStatus.SCREENING,
                Action.RESUME,
                Permission.CAND_MOVE,
                false
        );
    }

    private ApplicationStatusTransition() {
        // Utility class.
    }

    /**
     * Registers one workflow rule.
     */
    private static void addRule(
            ApplicationStatus from,
            ApplicationStatus to,
            Action action,
            Permission permission,
            boolean reasonRequired
    ) {
        TransitionRule rule = new TransitionRule(
                from,
                to,
                action,
                permission,
                reasonRequired
        );

        RULES
                .computeIfAbsent(
                        action,
                        ignored -> new HashSet<>()
                )
                .add(rule);

        ALLOWED_TRANSITIONS
                .computeIfAbsent(
                        from,
                        ignored -> EnumSet.noneOf(ApplicationStatus.class)
                )
                .add(to);
    }

    private static void addSystemRule(ApplicationStatus from, ApplicationStatus to, Action action) {
        SYSTEM_RULES
                .computeIfAbsent(action, ignored -> new HashSet<>())
                .add(new TransitionRule(from, to, action, null, false));
    }

    /**
     * Finds a SYSTEM-ONLY rule. Only for trusted internal callers — never
     * reachable from the staff status API.
     */
    public static Optional<TransitionRule> findSystemRule(
            ApplicationStatus from,
            Action action
    ) {
        if (from == null || action == null) {
            return Optional.empty();
        }
        return SYSTEM_RULES
                .getOrDefault(action, Collections.emptySet())
                .stream()
                .filter(rule -> rule.from() == from)
                .findFirst();
    }

    /**
     * Finds a rule using current status and action.
     */
    public static Optional<TransitionRule> find(
            ApplicationStatus from,
            Action action
    ) {
        if (from == null || action == null) {
            return Optional.empty();
        }

        return RULES
                .getOrDefault(action, Collections.emptySet())
                .stream()
                .filter(rule -> rule.from() == from)
                .findFirst();
    }

    /**
     * Finds a rule leading to the specified target status for the given action.
     * Used for idempotent status updates when the application is already at the target status.
     */
    public static Optional<TransitionRule> findRuleLeadingTo(
            ApplicationStatus targetStatus,
            Action action
    ) {
        if (targetStatus == null || action == null) {
            return Optional.empty();
        }

        return RULES
                .getOrDefault(action, Collections.emptySet())
                .stream()
                .filter(rule -> rule.to() == targetStatus)
                .findFirst();
    }

    /**
     * Finds a rule using source and target status.
     */
    public static Optional<TransitionRule> find(
            ApplicationStatus from,
            ApplicationStatus to
    ) {
        if (from == null || to == null) {
            return Optional.empty();
        }

        for (Set<TransitionRule> rules : RULES.values()) {
            for (TransitionRule rule : rules) {
                if (rule.from() == from && rule.to() == to) {
                    return Optional.of(rule);
                }
            }
        }

        return Optional.empty();
    }

    /**
     * Existing source -> target validation.
     *
     * Kept because the current ApplicationService uses this method.
     */
    public static boolean isAllowed(
            ApplicationStatus from,
            ApplicationStatus to
    ) {
        if (from == null || to == null) {
            return false;
        }

        /*
         * Preserve the current application's behavior for same-status
         * updates.
         */
        if (from == to) {
            return true;
        }

        return ALLOWED_TRANSITIONS
                .getOrDefault(
                        from,
                        Collections.emptySet()
                )
                .contains(to);
    }

    /**
     * Checks whether an action is valid from the current status.
     */
    public static boolean isActionAllowed(
            ApplicationStatus from,
            Action action
    ) {
        return find(from, action).isPresent();
    }

    /**
     * Checks whether a reason is required for a source -> target move.
     */
    public static boolean requiresReason(
            ApplicationStatus from,
            ApplicationStatus to
    ) {
        return find(from, to)
                .map(TransitionRule::reasonRequired)
                .orElse(false);
    }

    /**
     * Checks whether a reason is required for an action.
     */
    public static boolean requiresReason(
            ApplicationStatus from,
            Action action
    ) {
        return find(from, action)
                .map(TransitionRule::reasonRequired)
                .orElse(false);
    }

    /**
     * Gets the permission required for an action.
     */
    public static Optional<Permission> getPermission(
            ApplicationStatus from,
            Action action
    ) {
        return find(from, action)
                .map(TransitionRule::permission);
    }

    /**
     * Gets the target status for an action.
     */
    public static Optional<ApplicationStatus> getTargetStatus(
            ApplicationStatus from,
            Action action
    ) {
        return find(from, action)
                .map(TransitionRule::to);
    }
}