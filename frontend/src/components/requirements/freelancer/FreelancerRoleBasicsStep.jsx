import React from "react";
import { workModeList } from "../../../lib/referenceData.js";
import { employmentTypeLabels, isTemporary, TEMPORARY_ONBOARDING_WARNING } from "../../../lib/employmentTypes.js";
import { Badge } from "../../ui/primitives.jsx";
import { jobStatusLabel, jobStatusColor } from "../../../lib/constants.js";

const DEPARTMENTS = ["Engineering", "Annotation", "Corporate"];

export default function FreelancerRoleBasicsStep({
  form,
  set,
  blur,
  showErr,
  errors,
  cls,
  err,
  suggestions,
  setJobType,
  editing,
  stepNumber = 1,
  footerSlot,
}) {
  const numVal = (v) => (String(v ?? "").trim() === "" || isNaN(Number(v)) ? null : Number(v));

  return (
    <section className="card form-section" aria-label="Role & client">
      <header>
        <span className="sec-no">{stepNumber}</span>
        <div>
          <h3>Role &amp; client</h3>
          <p className="muted">Who the freelance hire is for, requisition basics, and openings count.</p>
        </div>
      </header>
      <div className="sec-body">
        <div className="grid-2">
          <div className="field">
            <label htmlFor="req-client">Client *</label>
            <input
              id="req-client"
              data-fk="client"
              className={cls("client")}
              list="client-options"
              placeholder="e.g. HAN Digital"
              value={form.client}
              onChange={(e) => set("client", e.target.value)}
              onBlur={() => blur("client")}
            />
            <datalist id="client-options">
              {(suggestions?.clients || []).map((c) => (
                <option key={c} value={c} />
              ))}
            </datalist>
            {err("client")}
          </div>

          <div className="field">
            <label htmlFor="req-role">Role title *</label>
            <input
              id="req-role"
              data-fk="role"
              className={cls("role")}
              placeholder="e.g. Senior Machine Learning Freelancer"
              value={form.role}
              onChange={(e) => set("role", e.target.value)}
              onBlur={() => blur("role")}
            />
            {err("role")}
          </div>

          <div className="field">
            <label htmlFor="req-dept">Department</label>
            <select
              id="req-dept"
              data-fk="department"
              className={cls("department")}
              value={form.department}
              onChange={(e) => set("department", e.target.value)}
              onBlur={() => blur("department")}
            >
              <option value="">— Unassigned —</option>
              {DEPARTMENTS.map((d) => (
                <option key={d} value={d}>
                  {d}
                </option>
              ))}
            </select>
          </div>

          <div className="field">
            <label htmlFor="req-location">Location *</label>
            <input
              id="req-location"
              data-fk="location"
              className={cls("location")}
              list="location-options"
              placeholder="e.g. Bengaluru, Karnataka"
              value={form.location}
              onChange={(e) => set("location", e.target.value)}
              onBlur={() => blur("location")}
            />
            <datalist id="location-options">
              {(suggestions?.locations || []).map((l) => (
                <option key={l} value={l} />
              ))}
            </datalist>
            {err("location")}
          </div>

          <div className="field">
            <label>Work mode *</label>
            <div className="pillset" data-fk="mode" tabIndex={-1}>
              {workModeList().map(({ label: m }) => (
                <button
                  type="button"
                  key={m}
                  className={`pill${form.mode === m ? " on" : ""}`}
                  onClick={() => set("mode", m)}
                >
                  {m}
                </button>
              ))}
            </div>
          </div>

          <div className="field">
            <label>Employment type *</label>
            <div className="pillset">
              {employmentTypeLabels().map((t) => (
                <button
                  type="button"
                  key={t}
                  className={`pill${form.job_type === t ? " on" : ""}`}
                  onClick={() => setJobType(t)}
                >
                  {t}
                </button>
              ))}
            </div>
            <div className="hint">
              Freelance work is priced by an engagement model, not a salary — completed via this 6-step wizard.
            </div>
            {isTemporary(form.job_type) && (
              <div className="hint warn" role="note">{TEMPORARY_ONBOARDING_WARNING}</div>
            )}
          </div>

          <div className="field" style={{ gridColumn: "1 / -1", marginTop: 4 }}>
            <h3 style={{ fontSize: 14, margin: "4px 0 2px" }}>Openings</h3>
          </div>
          <div className="field">
            <label>No. of positions *</label>
            <div className="stepper">
              <button
                type="button"
                className="icon-btn"
                onClick={() =>
                  set("no_of_positions", String(Math.max(1, (numVal(form.no_of_positions) || 1) - 1)))
                }
              >
                −
              </button>
              <input
                data-fk="no_of_positions"
                className={cls("no_of_positions")}
                inputMode="numeric"
                value={form.no_of_positions}
                onChange={(e) => set("no_of_positions", e.target.value.replace(/\D/g, ""))}
                onBlur={() => blur("no_of_positions")}
              />
              <button
                type="button"
                className="icon-btn"
                onClick={() =>
                  set("no_of_positions", String(Math.min(999, (numVal(form.no_of_positions) || 0) + 1)))
                }
              >
                ＋
              </button>
            </div>
            {err("no_of_positions")}
          </div>

          {editing && (
            <div className="field">
              <label>Status</label>
              <div className="chip-row">
                <Badge text={jobStatusLabel(form.job_status)} color={jobStatusColor(form.job_status)} />
              </div>
            </div>
          )}
        </div>

        {footerSlot}
      </div>
    </section>
  );
}
