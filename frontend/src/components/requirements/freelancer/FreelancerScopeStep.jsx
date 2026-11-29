import React from "react";

export default function FreelancerScopeStep({
  eng,
  setEng,
  showErr,
  errors,
  blur,
  stepNumber = 3,
  footerSlot,
}) {
  const upd = (key, value) => setEng({ ...eng, [key]: value });
  const err = (key) => (showErr(key) ? <div className="field-err">{errors[key]}</div> : null);
  const cls = (key) => (showErr(key) ? "invalid" : "");

  const setList = (key, index, value) => upd(key, eng[key].map((v, i) => (i === index ? value : v)));
  const addToList = (key) => upd(key, [...eng[key], ""]);
  const removeFromList = (key, index) =>
    upd(key, eng[key].length > 1 ? eng[key].filter((_, i) => i !== index) : [""]);

  const ListEditor = ({ field, fk, label, placeholder }) => (
    <div className="field">
      <label>{label}</label>
      {(eng[field] || [""]).map((value, i) => (
        <div key={i} className="chip-row" style={{ marginBottom: 6 }}>
          <input
            data-fk={i === 0 ? fk : undefined}
            className={i === 0 ? cls(fk) : ""}
            value={value}
            placeholder={placeholder}
            style={{ flex: 1 }}
            aria-label={`${label} ${i + 1}`}
            onChange={(e) => setList(field, i, e.target.value)}
            onBlur={() => blur(fk)}
          />
          <button
            type="button"
            className="btn btn-sm"
            onClick={() => removeFromList(field, i)}
            aria-label={`Remove ${label.toLowerCase()} ${i + 1}`}
          >
            ✕
          </button>
        </div>
      ))}
      <button type="button" className="btn btn-sm" onClick={() => addToList(field)}>
        ＋ Add
      </button>
      {err(fk)}
    </div>
  );

  return (
    <section className="card form-section" aria-label="Project scope">
      <header>
        <span className="sec-no">{stepNumber}</span>
        <div>
          <h3>Project scope</h3>
          <p className="muted">
            High-level business context, tangible deliverables, and criteria for accepting the work.
          </p>
        </div>
      </header>
      <div className="sec-body">
        <div className="scope-purpose-card notice-bar" style={{ background: "var(--surface-2)", borderColor: "var(--border)" }}>
          <span style={{ fontSize: 16 }}>📋</span>
          <div>
            <strong>Distinct Business Purpose:</strong> This section defines the client's business objectives and deliverables for this freelance engagement. Candidate qualifications, day-to-day responsibilities, and interview context are recorded in the <strong>Job Description (Step 6)</strong>.
          </div>
        </div>

        <div className="field">
          <label htmlFor="eng-overview">Project overview *</label>
          <textarea
            id="eng-overview"
            data-fk="eng_overview"
            className={cls("eng_overview")}
            rows={3}
            placeholder="High-level purpose of the project, problem statement, and primary project objectives..."
            value={eng.overview}
            onChange={(e) => upd("overview", e.target.value)}
            onBlur={() => blur("eng_overview")}
          />
          {err("eng_overview") || (
            <div className="hint">
              Summarizes why this project exists. Avoid copying full candidate job duties here.
            </div>
          )}
        </div>

        <div className="field">
          <label htmlFor="eng-scope">Detailed scope</label>
          <textarea
            id="eng-scope"
            rows={4}
            placeholder="Technical boundaries, deliverables context, tools or systems involved..."
            value={eng.scope}
            onChange={(e) => upd("scope", e.target.value)}
          />
          <div className="hint">Responsibilities stay in the job description in Step 6.</div>
        </div>

        <div className="grid-2">
          {ListEditor({
            field: "deliverables",
            fk: "eng_deliverables",
            label: "Deliverables *",
            placeholder: "e.g. 10,000 labelled images / Production microservice",
          })}
          {ListEditor({
            field: "acceptance",
            fk: "eng_acceptance",
            label: "Acceptance criteria",
            placeholder: "e.g. 98% agreement with the gold set / All tests passing",
          })}
        </div>

        {footerSlot}
      </div>
    </section>
  );
}
