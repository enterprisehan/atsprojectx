import React from "react";
import { budgetUnitLabel } from "../../../lib/freelancerEngagement.js";

export default function FreelancerPricingStep({
  eng,
  setEng,
  opts,
  showErr,
  errors,
  blur,
  budgetSlot,
  stepNumber = 2,
  footerSlot,
}) {
  const upd = (key, value) => setEng({ ...eng, [key]: value });
  const err = (key) => (showErr(key) ? <div className="field-err">{errors[key]}</div> : null);
  const cls = (key) => (showErr(key) ? "invalid" : "");

  if (opts.loading) {
    return (
      <section className="card form-section" aria-label="Engagement and pricing">
        <header>
          <span className="sec-no">{stepNumber}</span>
          <div>
            <h3>Engagement &amp; pricing</h3>
            <p className="muted">Loading pricing models and payment basis options…</p>
          </div>
        </header>
        <div className="sec-body hint">Loading freelancer options…</div>
      </section>
    );
  }

  if (opts.error) {
    return (
      <section className="card form-section" aria-label="Engagement and pricing">
        <header>
          <span className="sec-no">{stepNumber}</span>
          <div>
            <h3>Engagement &amp; pricing</h3>
            <p className="muted">Error loading options.</p>
          </div>
        </header>
        <div className="sec-body field-err">
          Freelancer options could not be loaded: {opts.error.message}
        </div>
      </section>
    );
  }

  const pricing = opts.byCode("PRICING_MODEL", eng.pricingModel);
  const unitLabel = budgetUnitLabel(opts, eng.pricingModel);
  const hoursRequired = !!pricing?.attributes?.requiresHoursPerWeek;

  const choices = (category, selected) => {
    const active = opts.options[category] || [];
    const extra = (Array.isArray(selected) ? selected : [selected])
      .filter(Boolean)
      .filter((code) => !active.some((o) => o.code === code))
      .map((code) => opts.byCode(category, code))
      .filter(Boolean);
    return [...active, ...extra];
  };

  const basisChoices = choices("PAYMENT_BASIS", eng.paymentBasis).filter((b) => {
    const allowed = b.attributes?.allowedPricingModels;
    return (
      !pricing ||
      !Array.isArray(allowed) ||
      !allowed.length ||
      allowed.includes(pricing.code) ||
      b.code === eng.paymentBasis
    );
  });

  return (
    <section className="card form-section" aria-label="Engagement and pricing">
      <header>
        <span className="sec-no">{stepNumber}</span>
        <div>
          <h3>Engagement &amp; pricing</h3>
          <p className="muted">
            How this freelance work is priced and paid. The budget is the job's indicative range
            {unitLabel ? `, quoted ${unitLabel}` : ""} — not any freelancer's agreed rate, which is set on their rate card.
          </p>
        </div>
      </header>
      <div className="sec-body">
        <div className="field">
          <label>Pricing model *</label>
          <div className="pillset" data-fk="eng_pricing" tabIndex={-1}>
            {choices("PRICING_MODEL", eng.pricingModel).map((o) => (
              <button
                type="button"
                key={o.code}
                className={`pill${eng.pricingModel === o.code ? " on" : ""}`}
                title={o.description || undefined}
                onClick={() => {
                  setEng({ ...eng, pricingModel: o.code });
                  blur("eng_pricing");
                }}
              >
                {o.label}{o.active ? "" : " (inactive)"}
              </button>
            ))}
          </div>
          {err("eng_pricing") || (pricing?.description ? <div className="hint">{pricing.description}</div> : null)}
        </div>

        <div className="grid-3">
          <div className="field">
            <label htmlFor="eng-basis">
              Payment basis{opts.category("PAYMENT_BASIS")?.requiredForFreelancer ? " *" : ""}
            </label>
            <select
              id="eng-basis"
              data-fk="eng_basis"
              className={cls("eng_basis")}
              value={eng.paymentBasis}
              onChange={(e) => upd("paymentBasis", e.target.value)}
              onBlur={() => blur("eng_basis")}
            >
              <option value="">— Select —</option>
              {basisChoices.map((o) => (
                <option key={o.code} value={o.code}>
                  {o.label}{o.active ? "" : " (inactive)"}
                </option>
              ))}
            </select>
            {err("eng_basis")}
          </div>

          <div className="field">
            <label htmlFor="eng-type">
              Engagement type{opts.category("ENGAGEMENT_TYPE")?.requiredForFreelancer ? " *" : ""}
            </label>
            <select
              id="eng-type"
              data-fk="eng_type"
              className={cls("eng_type")}
              value={eng.engagementType}
              onChange={(e) => upd("engagementType", e.target.value)}
              onBlur={() => blur("eng_type")}
            >
              <option value="">— Select —</option>
              {choices("ENGAGEMENT_TYPE", eng.engagementType).map((o) => (
                <option key={o.code} value={o.code}>
                  {o.label}{o.active ? "" : " (inactive)"}
                </option>
              ))}
            </select>
            {err("eng_type")}
          </div>

          {hoursRequired && (
            <div className="field">
              <label htmlFor="eng-hours">Expected hours per week *</label>
              <input
                id="eng-hours"
                data-fk="eng_hours"
                className={cls("eng_hours")}
                inputMode="numeric"
                placeholder="e.g. 20"
                value={eng.hours}
                onChange={(e) => upd("hours", e.target.value.replace(/\D/g, ""))}
                onBlur={() => blur("eng_hours")}
              >
              </input>
              {err("eng_hours")}
            </div>
          )}
        </div>

        {budgetSlot}

        {footerSlot}
      </div>
    </section>
  );
}

