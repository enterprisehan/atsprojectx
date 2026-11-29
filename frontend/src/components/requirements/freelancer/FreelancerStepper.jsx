import React from "react";

export const FREELANCER_STEPS = [
  { id: 1, title: "Role & client", shortTitle: "Basics", subtitle: "Role, client & openings" },
  { id: 2, title: "Engagement & pricing", shortTitle: "Pricing", subtitle: "Pricing model & budget" },
  { id: 3, title: "Project scope", shortTitle: "Scope", subtitle: "Deliverables & acceptance" },
  { id: 4, title: "Milestones & payment", shortTitle: "Milestones", subtitle: "Milestones & conditions" },
  { id: 5, title: "Timeline & availability", shortTitle: "Timeline", subtitle: "Schedule & hours" },
  { id: 6, title: "Skills & experience", shortTitle: "Review", subtitle: "Skills, JD & review" },
];

export default function FreelancerStepper({
  currentStep,
  onSelectStep,
  stepStatus = {},
  viewMode = "wizard", // "wizard" | "all"
  onToggleViewMode,
  showMilestones = true,
  milestonesRequired = false,
}) {
  return (
    <div className="freelancer-stepper-wrap" aria-label="Freelancer Requisition Progress">
      <div className="stepper-top-bar">
        <div className="stepper-mode-indicator">
          <span className="badge primary">Freelancer 6-Step Requisition</span>
          <span className="stepper-mode-hint">
            {viewMode === "wizard"
              ? `Step ${currentStep} of 6: ${FREELANCER_STEPS.find((s) => s.id === currentStep)?.title}`
              : "Showing all 6 sections"}
          </span>
        </div>
        {onToggleViewMode && (
          <div className="stepper-view-toggle">
            <button
              type="button"
              className={`btn btn-xs ${viewMode === "wizard" ? "btn-primary" : "btn-outline"}`}
              onClick={() => onToggleViewMode("wizard")}
              title="Focus on one step at a time with guided navigation"
            >
              Step-by-Step
            </button>
            <button
              type="button"
              className={`btn btn-xs ${viewMode === "all" ? "btn-primary" : "btn-outline"}`}
              onClick={() => onToggleViewMode("all")}
              title="Expand all 6 sections for continuous scrolling and review"
            >
              All Sections
            </button>
          </div>
        )}
      </div>

      <nav className="freelancer-stepper-nav" aria-label="Freelancer Wizard Steps">
        {FREELANCER_STEPS.map((s) => {
          const isActive = viewMode === "wizard" && currentStep === s.id;
          const isComplete = !!stepStatus[s.id]?.isComplete;
          const hasError = !!stepStatus[s.id]?.hasError;
          const isMilestoneStep = s.id === 4;

          let badgeText = null;
          if (isMilestoneStep) {
            if (!showMilestones) badgeText = "N/A";
            else if (milestonesRequired) badgeText = "Required";
            else badgeText = "Optional";
          }

          return (
            <button
              key={s.id}
              type="button"
              className={`stepper-step-tab ${isActive ? "active" : ""} ${isComplete ? "complete" : ""} ${hasError ? "has-err" : ""}`}
              onClick={() => onSelectStep(s.id)}
              aria-current={isActive ? "step" : undefined}
            >
              <div className="step-circle-badge">
                {isComplete ? "✓" : s.id}
              </div>
              <div className="step-label-group">
                <span className="step-num-label">
                  Step {s.id}
                  {badgeText && <span className={`step-mini-pill ${badgeText === 'N/A' ? 'muted' : ''}`}>{badgeText}</span>}
                </span>
                <span className="step-heading">{s.title}</span>
                <span className="step-sub-label">{s.subtitle}</span>
              </div>
            </button>
          );
        })}
      </nav>
    </div>
  );
}
