package com.handigital.talenthiring.authservice.permissions;

import java.util.List;

/**
 * Built-in role seeds — direct port of Python's {@code DEFAULT_ROLES}
 * (app/permissions/modules.py). Seeded per-tenant on first role read for that
 * tenant (see {@code PermissionService}), since Python has no platform/global
 * role concept to seed from.
 */
public final class DefaultRoles {

    private DefaultRoles() {
    }

    public record Seed(String name, String label, String description, List<String> modules,
                        boolean admin, boolean builtin) {
    }

    // P1 (V10 migrates existing tenants the same way): pipeline_moves and
    // interview_feedback keep what candidates / calendar used to grant. The
    // Recruiter no longer holds hm_review — hiring-manager decisions belong to
    // the hiring manager, not to the recruiter who owns the candidate.
    private static final List<String> RECRUITER_MODULES = List.of(
            "dashboard", "requirements", "candidates", "add_candidate",
            "rate_cards", "profile_analysis", "analytics", "calendar",
            "candidate_portal", "screening", "pipeline_moves", "interview_feedback");

    private static final List<String> HIRING_MANAGER_MODULES = List.of(
            "dashboard", "requirements", "candidates",
            "profile_analysis", "analytics", "calendar",
            "candidate_portal", "hm_review", "jd_approval", "pipeline_moves", "interview_feedback");

    // An Interview Panelist sees candidates and gives feedback on the interviews
    // they sit on. No calendar (scheduling) and no pipeline_moves (hold / drop /
    // duplicate).
    private static final List<String> INTERVIEWER_MODULES = List.of(
            "dashboard", "candidates", "interview_feedback", "candidate_portal");

    public static final List<Seed> SEEDS = List.of(
            new Seed("SYSTEM_ADMIN", "System Administrator",
                    "Full application administration including user management, "
                            + "role/permission administration, system configuration, "
                            + "security/audit visibility, and unrestricted access to hiring operations.",
                    Modules.ALL_MODULE_KEYS, true, true),
            new Seed("MANAGEMENT", "Management",
                    "Senior management such as CEO, Director, VP, or other business leadership. "
                            + "Provides hiring oversight, management visibility, approvals, "
                            + "and business-level reporting.",
                    Modules.ALL_MODULE_KEYS, true, true),
            new Seed("HR_MANAGER", "HR Manager",
                    "HR leadership and HR operations responsible for hiring management, "
                            + "candidate/application oversight, HR decisions, offers, onboarding, "
                            + "documentation, and compliance.",
                    Modules.ALL_MODULE_KEYS, true, true),
            new Seed("RECRUITER", "Recruiter",
                    "Recruitment team member responsible for candidate sourcing, candidate management, "
                            + "screening, application processing, candidate movement, "
                            + "and recruitment coordination.",
                    RECRUITER_MODULES, false, true),
            new Seed("HIRING_MANAGER", "Hiring Manager",
                    "Hiring owner responsible for reviewing and making hiring decisions for candidates "
                            + "associated with jobs assigned to that hiring manager.",
                    HIRING_MANAGER_MODULES, false, true),
            new Seed("INTERVIEW_PANELIST", "Interview Panelist",
                    "Person assigned to participate in candidate interviews, conduct interview rounds, "
                            + "and submit interview feedback.",
                    INTERVIEWER_MODULES, false, true),
            new Seed("CANDIDATE", "Candidate",
                    "Candidate with access to personal application portal.",
                    List.of("candidate_portal"), false, true)
    );
}
