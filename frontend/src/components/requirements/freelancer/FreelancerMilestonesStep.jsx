import React from "react";
import { BLANK_MILESTONE, milestonesApply } from "../../../lib/freelancerEngagement.js";

export default function FreelancerMilestonesStep({
  eng,
  setEng,
  opts,
  showErr,
  errors,
  blur,
  currency = "INR",
  symbol = "₹",
  stepNumber = 4,
  footerSlot,
  onContinue,
}) {
  const upd = (key, value) => setEng({ ...eng, [key]: value });
  const err = (key) => (showErr(key) ? <div className="field-err">{errors[key]}</div> : null);

  const pricing = opts.byCode("PRICING_MODEL", eng.pricingModel);
  const showMilestones = milestonesApply(opts, eng.pricingModel);
  const milestonesRequired = !!pricing?.attributes?.requiresMilestones;

  const setMilestone = (index, patch) =>
    upd(
      "milestones",
      eng.milestones.map((m, i) => (i === index ? { ...m, ...patch } : m))
    );

  const totalValue = (eng.milestones || []).reduce((acc, m) => {
    const v = parseFloat(m.value);
    return isNaN(v) ? acc : acc + v;
  }, 0);

  const hasPercentages = (eng.milestones || []).some((m) => m.kind === "percentage");
  const hasAmounts = (eng.milestones || []).some((m) => m.kind === "amount");

  if (!showMilestones) return null;

  return (
    <section className="card form-section" aria-label="Milestones and payment">
      <header>
        <span className="sec-no">{stepNumber}</span>
        <div>
          <h3>Milestones &amp; payment</h3>
          <p className="muted">
            {showMilestones
              ? milestonesRequired
                ? `${pricing?.label || "This model"} requires at least one milestone.`
                : "Optional. Define staged deliverables and payment release criteria."
              : `Milestones do not apply to the ${pricing?.label || "selected"} pricing model.`}
          </p>
        </div>
      </header>
      <div className="sec-body" data-fk="eng_milestones" tabIndex={-1}>
        {!showMilestones ? (
          <div className="card card-pad" style={{ background: "var(--surface-2)", marginBottom: 16 }}>
            <div style={{ display: "flex", alignItems: "center", gap: 12 }}>
              <span style={{ fontSize: 24 }}>ℹ️</span>
              <div style={{ flex: 1 }}>
                <strong>No Milestones Required</strong>
                <p className="muted" style={{ margin: "4px 0 0", fontSize: 13 }}>
                  The selected pricing model (<strong>{pricing?.label || "Hourly / Retainer"}</strong>) does not use milestone-based disbursements.
                  Payment is processed directly against approved timesheets or recurring monthly fees.
                </p>
              </div>
              <span className="badge gray">Not Required</span>
            </div>
            {onContinue && (
              <div style={{ marginTop: 14 }}>
                <button type="button" className="btn btn-sm btn-primary" onClick={onContinue}>
                  Continue to Step 5: Timeline &amp; Availability →
                </button>
              </div>
            )}
          </div>
        ) : (
          <>
            <div className="milestone-help-bar notice-bar" style={{ background: "var(--surface-2)", borderColor: "var(--border)" }}>
              <span style={{ fontSize: 16 }}>💡</span>
              <div>
                {milestonesRequired ? (
                  <span><strong>Required:</strong> Please add at least one milestone for {pricing?.label}.</span>
                ) : (
                  <span><strong>Optional:</strong> You may add milestones now, or leave this empty if work is accepted as a single project deliverable.</span>
                )}
                {eng.milestones.length > 0 && (
                  <div style={{ marginTop: 4, fontSize: 12 }}>
                    Current total:{" "}
                    <strong>
                      {hasPercentages && !hasAmounts
                        ? `${totalValue.toFixed(1)}% / 100%`
                        : hasAmounts && !hasPercentages
                        ? `${symbol}${totalValue.toLocaleString()}`
                        : `${totalValue} (mixed kinds)`}
                    </strong>
                  </div>
                )}
              </div>
            </div>

            {eng.milestones.map((m, i) => (
              <div key={i} className="card card-pad" style={{ marginBottom: 12 }} data-testid="milestone-row">
                <div className="grid-2">
                  <div className="field">
                    <label htmlFor={`ms-desc-${i}`}>Milestone {i + 1} *</label>
                    <input
                      id={`ms-desc-${i}`}
                      placeholder="e.g. Phase 1 Data Ingestion Architecture"
                      value={m.description}
                      onChange={(e) => setMilestone(i, { description: e.target.value })}
                    />
                  </div>
                  <div className="field">
                    <label htmlFor={`ms-date-${i}`}>Target completion date</label>
                    <input
                      id={`ms-date-${i}`}
                      type="date"
                      value={m.targetDate}
                      onChange={(e) => setMilestone(i, { targetDate: e.target.value })}
                    />
                  </div>
                </div>

                <div className="grid-3">
                  <div className="field">
                    <label htmlFor={`ms-kind-${i}`}>Value as</label>
                    <select
                      id={`ms-kind-${i}`}
                      value={m.kind}
                      onChange={(e) => setMilestone(i, { kind: e.target.value })}
                    >
                      <option value="percentage">Percentage of total (%)</option>
                      <option value="amount">Fixed Amount ({currency})</option>
                    </select>
                  </div>
                  <div className="field">
                    <label htmlFor={`ms-value-${i}`}>
                      {m.kind === "amount" ? `Amount (${symbol})` : "Percentage (%)"} *
                    </label>
                    <input
                      id={`ms-value-${i}`}
                      inputMode="decimal"
                      placeholder={m.kind === "amount" ? "50000" : "25"}
                      value={m.value}
                      onChange={(e) => setMilestone(i, { value: e.target.value.replace(/[^\d.]/g, "") })}
                    />
                  </div>
                  <div className="field">
                    <label htmlFor={`ms-cond-${i}`}>Payment release condition</label>
                    <input
                      id={`ms-cond-${i}`}
                      value={m.paymentConditions}
                      placeholder="e.g. On client QA sign-off"
                      onChange={(e) => setMilestone(i, { paymentConditions: e.target.value })}
                    />
                  </div>
                </div>

                <div style={{ display: "flex", justifyContent: "flex-end" }}>
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    onClick={() => upd("milestones", eng.milestones.filter((_, j) => j !== i))}
                  >
                    Remove milestone {i + 1}
                  </button>
                </div>
              </div>
            ))}

            <button
              type="button"
              className="btn btn-sm"
              onClick={() => {
                upd("milestones", [...eng.milestones, { ...BLANK_MILESTONE }]);
                blur("eng_milestones");
              }}
            >
              ＋ Add milestone
            </button>
            {err("eng_milestones")}
          </>
        )}

        {footerSlot}
      </div>
    </section>
  );
}
