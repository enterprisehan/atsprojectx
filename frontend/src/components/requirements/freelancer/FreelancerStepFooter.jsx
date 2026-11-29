import React from "react";
import { SubmitButton } from "../../ui/form.jsx";

export default function FreelancerStepFooter({
  currentStep,
  totalSteps = 6,
  nextStepTitle = "",
  prevStepTitle = "",
  onPrev,
  onNext,
  onSaveDraft,
  onSubmit,
  saving = false,
  editing = false,
  valid = true,
}) {
  const isLast = currentStep === totalSteps;

  return (
    <div className="freelancer-step-footer">
      <div className="step-footer-left">
        {currentStep > 1 && (
          <button
            type="button"
            className="btn btn-outline"
            onClick={onPrev}
            title={prevStepTitle ? `Back to ${prevStepTitle}` : "Previous Step"}
          >
            ← Back
          </button>
        )}
        {onSaveDraft && (
          <button
            type="button"
            className="btn btn-ghost"
            onClick={onSaveDraft}
            title="Save your current progress to local draft"
          >
            💾 Save Draft
          </button>
        )}
      </div>

      <div className="step-footer-indicator">
        <span className="step-count-text">
          Step <strong>{currentStep}</strong> of <strong>{totalSteps}</strong>
        </span>
      </div>

      <div className="step-footer-right">
        {!isLast ? (
          <button
            type="button"
            className="btn btn-primary"
            onClick={onNext}
          >
            Continue to Step {currentStep + 1}: {nextStepTitle || "Next"} →
          </button>
        ) : (
          <SubmitButton loading={saving} onClick={onSubmit}>
            {editing ? "Save changes" : "Review & Post Requirement"}
          </SubmitButton>
        )}
      </div>
    </div>
  );
}

