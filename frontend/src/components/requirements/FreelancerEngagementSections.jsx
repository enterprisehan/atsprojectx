// Modularized Freelancer Engagement Sections (Stage 1)
// Exports individual step components and a composite wrapper for backwards compatibility.
import React from "react";
import FreelancerPricingStep from "./freelancer/FreelancerPricingStep.jsx";
import FreelancerScopeStep from "./freelancer/FreelancerScopeStep.jsx";
import FreelancerMilestonesStep from "./freelancer/FreelancerMilestonesStep.jsx";
import FreelancerTimelineStep from "./freelancer/FreelancerTimelineStep.jsx";
import { milestonesApply } from "../../lib/freelancerEngagement.js";

export { default as FreelancerPricingStep } from "./freelancer/FreelancerPricingStep.jsx";
export { default as FreelancerScopeStep } from "./freelancer/FreelancerScopeStep.jsx";
export { default as FreelancerMilestonesStep } from "./freelancer/FreelancerMilestonesStep.jsx";
export { default as FreelancerTimelineStep } from "./freelancer/FreelancerTimelineStep.jsx";
export { default as FreelancerRoleBasicsStep } from "./freelancer/FreelancerRoleBasicsStep.jsx";
export { default as FreelancerReviewStep } from "./freelancer/FreelancerReviewStep.jsx";
export { default as FreelancerStepper, FREELANCER_STEPS } from "./freelancer/FreelancerStepper.jsx";
export { default as FreelancerStepFooter } from "./freelancer/FreelancerStepFooter.jsx";

export default function FreelancerEngagementSections({
  eng,
  setEng,
  opts,
  showErr,
  errors,
  blur,
  currency,
  symbol,
  budgetSlot,
  startNumber = 2,
}) {
  const showMilestones = milestonesApply(opts, eng.pricingModel);

  return (
    <>
      <FreelancerPricingStep
        eng={eng}
        setEng={setEng}
        opts={opts}
        showErr={showErr}
        errors={errors}
        blur={blur}
        budgetSlot={budgetSlot}
        stepNumber={startNumber}
      />
      <FreelancerScopeStep
        eng={eng}
        setEng={setEng}
        showErr={showErr}
        errors={errors}
        blur={blur}
        stepNumber={startNumber + 1}
      />
      {showMilestones && (
        <FreelancerMilestonesStep
          eng={eng}
          setEng={setEng}
          opts={opts}
          showErr={showErr}
          errors={errors}
          blur={blur}
          currency={currency}
          symbol={symbol}
          stepNumber={startNumber + 2}
        />
      )}
      <FreelancerTimelineStep
        eng={eng}
        setEng={setEng}
        opts={opts}
        showErr={showErr}
        errors={errors}
        blur={blur}
        stepNumber={startNumber + (showMilestones ? 3 : 2)}
      />
    </>
  );
}
