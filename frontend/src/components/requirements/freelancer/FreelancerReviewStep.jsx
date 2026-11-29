import React from "react";

export default function FreelancerReviewStep({
  form,
  set,
  blur,
  showErr,
  errors,
  cls,
  err,
  skillDraft,
  setSkillDraft,
  addSkill,
  removeSkill,
  preferredDraft,
  setPreferredDraft,
  addPreferred,
  removePreferred,
  file,
  fileRef,
  fileError,
  dragOver,
  setDragOver,
  acceptFile,
  jobMeta,
  setFile,
  hmOptions,
  recruiterOptions,
  filteredRecruiters,
  recruiterQuery,
  setRecruiterQuery,
  toggleRecruiter,
  selectAllRecruiters,
  hiringManagerName,
  money,
  jobOptions,
  stepNumber = 6,
  footerSlot,
}) {
  const e = form.eng;
  const label = (cat, code) => (code ? jobOptions.byCode(cat, code)?.label || code : "—");
  const unitLabel = jobOptions.byCode("PRICING_MODEL", e.pricingModel)?.attributes?.budgetUnit;

  // Anti-duplication starter draft generator (Correction 1)
  const populateDraftFromOverview = () => {
    const roleTitle = form.role.trim() || "Freelance Specialist";
    const overview = e.overview.trim();
    const deliverablesList = (e.deliverables || []).filter((d) => d.trim());
    const skillsList = form.skills.length ? form.skills.join(", ") : "relevant technologies";

    const draft = [
      `Role: ${roleTitle}`,
      overview ? `Project Context: ${overview}` : "",
      "",
      "Responsibilities & Delivery Scope:",
      ...(deliverablesList.length
        ? deliverablesList.map((d) => `- Deliver ${d}`)
        : ["- Deliver agreed project scope and deliverables per milestones"]),
      "- Participate in scheduled collaboration syncs and progress reviews",
      "- Ensure high standard of deliverables against agreed acceptance criteria",
      "",
      "Required Background:",
      `- Hands-on expertise with ${skillsList}`,
      form.experience_min ? `- At least ${form.experience_min} years of relevant freelance/consulting experience` : "",
    ]
      .filter((line) => line !== null && line !== undefined)
      .join("\n");

    set("detailed_jd", draft);
    blur("detailed_jd");
  };

  return (
    <section className="card form-section" aria-label="Skills & experience">
      <header>
        <span className="sec-no">{stepNumber}</span>
        <div>
          <h3>Skills &amp; experience</h3>
          <p className="muted">
            Candidate screening skills, detailed role description, team assignment, and final review before posting.
          </p>
        </div>
      </header>
      <div className="sec-body">
        {/* Skills & Experience */}
        <div className="field" style={{ maxWidth: 320 }}>
          <label htmlFor="freelance-min-exp">Minimum relevant experience (yrs)</label>
          <input
            id="freelance-min-exp"
            data-fk="experience_min"
            className={cls("experience_min")}
            inputMode="decimal"
            placeholder="Optional, e.g. 3"
            value={form.experience_min}
            onChange={(e) => set("experience_min", e.target.value)}
            onBlur={() => blur("experience_min")}
          />
          {err("experience_min") || (
            <div className="hint">Optional floor for profile matching; freelancers are not banded by hiring level.</div>
          )}
        </div>

        <div className="field">
          <label>Required skills *</label>
          <div
            className={`chip-input${showErr("skills") ? " invalid" : ""}`}
            onClick={() => document.querySelector('[data-fk="skills"]')?.focus()}
          >
            {form.skills.map((s) => (
              <span className="chip" key={s}>
                {s}
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    removeSkill(s);
                  }}
                  aria-label={`Remove ${s}`}
                >
                  ✕
                </button>
              </span>
            ))}
            <input
              data-fk="skills"
              placeholder={form.skills.length ? "Add another…" : "e.g. React, Python, Data Annotation"}
              value={skillDraft}
              onChange={(e) => {
                const v = e.target.value;
                if (v.includes(",")) addSkill(v);
                else setSkillDraft(v);
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") {
                  e.preventDefault();
                  addSkill(skillDraft);
                } else if (e.key === "Backspace" && !skillDraft && form.skills.length) {
                  removeSkill(form.skills[form.skills.length - 1]);
                }
              }}
              onBlur={() => {
                if (skillDraft.trim()) addSkill(skillDraft);
                blur("skills");
              }}
            />
          </div>
          {err("skills") || <div className="hint">{form.skills.length} skill{form.skills.length === 1 ? "" : "s"} added</div>}
        </div>

        <div className="field">
          <label htmlFor="preferred-skills">Preferred skills</label>
          <div className="chip-input" onClick={() => document.getElementById("preferred-skills")?.focus()}>
            {form.preferred_skills.map((s) => (
              <span className="chip" key={s}>
                {s}
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    removePreferred(s);
                  }}
                  aria-label={"Remove " + s}
                >
                  ✕
                </button>
              </span>
            ))}
            <input
              id="preferred-skills"
              placeholder={form.preferred_skills.length ? "Add another…" : "Nice to have, e.g. Docker, GraphQL"}
              value={preferredDraft}
              onChange={(e) => {
                const v = e.target.value;
                if (v.includes(",")) addPreferred(v);
                else setPreferredDraft(v);
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") {
                  e.preventDefault();
                  addPreferred(preferredDraft);
                } else if (e.key === "Backspace" && !preferredDraft && form.preferred_skills.length) {
                  removePreferred(form.preferred_skills[form.preferred_skills.length - 1]);
                }
              }}
              onBlur={() => {
                if (preferredDraft.trim()) addPreferred(preferredDraft);
              }}
            />
          </div>
        </div>

        {/* Job Description (Distinct Business Purpose & Anti-Duplication Helper) */}
        <div style={{ marginTop: 24, paddingTop: 18, borderTop: "1px solid var(--border)" }}>
          <div className="notice-bar" style={{ background: "var(--surface-2)", borderColor: "var(--border)", marginBottom: 12 }}>
            <span style={{ fontSize: 16 }}>📝</span>
            <div style={{ flex: 1 }}>
              <strong>Distinct Purpose:</strong> The Job Description specifies day-to-day candidate responsibilities, tools, and profile expectations. High-level project objectives are already captured in Step 3.
            </div>
            {e.overview && (
              <button
                type="button"
                className="btn btn-xs btn-outline"
                onClick={populateDraftFromOverview}
                title="Populate responsibilities draft based on project overview and deliverables"
              >
                ✨ Seed from Project Overview
              </button>
            )}
          </div>

          <div className="field">
            <label>Detailed JD *</label>
            <textarea
              data-fk="detailed_jd"
              className={cls("detailed_jd")}
              rows={8}
              placeholder="Responsibilities, execution expectations, technical environment, and interview/screening process…"
              value={form.detailed_jd}
              onChange={(e) => set("detailed_jd", e.target.value)}
              onBlur={() => blur("detailed_jd")}
            />
            <div className="counter-row">
              {err("detailed_jd") || <span className="hint">Aim for a few clear paragraphs.</span>}
              <span className="spacer" />
              <span className={`hint${(form.detailed_jd || "").trim().length < 40 ? " warn" : ""}`}>
                {(form.detailed_jd || "").trim().length} characters (min 40)
              </span>
            </div>
          </div>

          <div className="field">
            <label>JD document (optional — PDF or DOCX, max 5 MB)</label>
            <div
              className={`dropzone${dragOver ? " over" : ""}${fileError ? " invalid" : ""}`}
              onClick={() => fileRef.current?.click()}
              onDragOver={(e) => {
                e.preventDefault();
                setDragOver(true);
              }}
              onDragLeave={() => setDragOver(false)}
              onDrop={(e) => {
                e.preventDefault();
                setDragOver(false);
                acceptFile(e.dataTransfer.files?.[0]);
              }}
            >
              <input
                ref={fileRef}
                type="file"
                accept=".pdf,.docx"
                hidden
                onChange={(e) => acceptFile(e.target.files?.[0])}
              />
              {file ? (
                <>
                  <div className="dz-ico ok">▣</div>
                  <div>
                    <strong>{file.name}</strong>
                    <div className="cell-sub">
                      {(file.size / 1024 / 1024).toFixed(2)} MB · click to replace
                    </div>
                  </div>
                  <div className="spacer" />
                  <button
                    type="button"
                    className="btn btn-sm"
                    onClick={(e) => {
                      e.stopPropagation();
                      setFile(null);
                      if (fileRef.current) fileRef.current.value = "";
                    }}
                  >
                    Remove
                  </button>
                </>
              ) : (
                <>
                  <div className="dz-ico">⭱</div>
                  <div>
                    <strong>Drop a file here or click to browse</strong>
                    <div className="cell-sub">
                      {jobMeta?.jd_pdf_present
                        ? "A JD is already on file — uploading replaces it."
                        : "PDF or DOCX"}
                    </div>
                  </div>
                </>
              )}
            </div>
            {fileError && <div className="field-err">{fileError}</div>}
          </div>
        </div>

        {/* Team Assignment */}
        <div style={{ marginTop: 24, paddingTop: 18, borderTop: "1px solid var(--border)" }}>
          <h4 style={{ fontSize: 14, marginBottom: 12 }}>Assign Recruiters &amp; Hiring Manager (Optional)</h4>

          <div className="field" style={{ marginBottom: 16 }}>
            <label>Hiring manager (optional){form.department ? ` — ${form.department}` : ""}</label>
            <select
              value={form.hiring_manager}
              onChange={(e) => set("hiring_manager", e.target.value)}
            >
              <option value="">— Unassigned (assign later) —</option>
              {(hmOptions?.options || []).map((o) => (
                <option key={o.id} value={o.id} disabled={o.is_active === false}>
                  {o.name} (@{o.username}){o.is_active === false ? " · inactive" : ""}
                </option>
              ))}
            </select>
          </div>

          <label>Assigned Recruiters</label>
          <div className="search" style={{ maxWidth: "none", marginBottom: 10, marginTop: 6 }}>
            <span className="ico">⌕</span>
            <input
              placeholder="Search recruiters by name or @username…"
              autoComplete="off"
              value={recruiterQuery}
              onChange={(e) => setRecruiterQuery(e.target.value)}
            />
          </div>

          {form.recruiters.length > 0 && (
            <div className="chip-row" style={{ marginBottom: 10 }}>
              {form.recruiters.map((rId) => {
                const match = (recruiterOptions.options || []).find((o) => String(o.id) === String(rId));
                const labelStr = match ? `${match.name} (@${match.username})` : `User #${rId}`;
                return (
                  <span className="chip" key={rId}>
                    {labelStr}
                    <button type="button" onClick={() => toggleRecruiter(rId)} aria-label={`Unassign ${labelStr}`}>
                      ✕
                    </button>
                  </span>
                );
              })}
            </div>
          )}

          <div className="toolbar" style={{ margin: "0 0 8px" }}>
            <button type="button" className="btn btn-sm" onClick={() => selectAllRecruiters(true)}>
              Select all
            </button>
            <button type="button" className="btn btn-sm" onClick={() => selectAllRecruiters(false)}>
              Clear
            </button>
          </div>

          <div className="picker">
            {filteredRecruiters.length ? (
              filteredRecruiters.map((o) => {
                const on = form.recruiters.includes(String(o.id));
                const off = o.active === false || o.is_active === false;
                return (
                  <label key={o.id || o.username} className={`picker-row${on ? " on" : ""}${off ? " off" : ""}`}>
                    <input
                      type="checkbox"
                      checked={on}
                      disabled={off}
                      onChange={() => toggleRecruiter(o.id)}
                    />
                    <div>
                      <div className="cell-strong">{o.name}</div>
                      <div className="cell-sub">@{o.username}{off ? " · inactive" : ""}</div>
                    </div>
                  </label>
                );
              })
            ) : (
              <div className="muted" style={{ padding: "14px 4px" }}>
                No recruiters match “{recruiterQuery}”.
              </div>
            )}
          </div>
          <div className="hint">{form.recruiters.length} assigned · optional, you can assign later from the list</div>
        </div>

        {/* Embedded Pre-Submission Review Summary (Stage 3) */}
        <div style={{ marginTop: 28, paddingTop: 18, borderTop: "2px solid var(--border)" }}>
          <h4 style={{ fontSize: 15, marginBottom: 12 }}>📋 Final Requisition Summary</h4>
          <div className="card card-pad" style={{ background: "var(--surface-2)" }}>
            <div className="review-kv">
              <dt>Role &amp; Client</dt>
              <dd><strong>{form.role || "—"}</strong> · {form.client || "—"} ({form.mode})</dd>

              <dt>Employment Type</dt>
              <dd><span className="badge primary">Freelancer</span> ({form.no_of_positions || 1} opening{(form.no_of_positions || 1) > 1 ? "s" : ""})</dd>

              <dt>Commercials</dt>
              <dd>
                {label("PRICING_MODEL", e.pricingModel)} · {label("PAYMENT_BASIS", e.paymentBasis)}
                <div style={{ marginTop: 2, fontWeight: 600 }}>
                  Budget: {money(form.budget_min, form.currency)} – {money(form.budget_max, form.currency)} {unitLabel ? `(${unitLabel})` : ""}
                </div>
              </dd>

              <dt>Project Scope</dt>
              <dd>
                <div>{e.overview || "—"}</div>
                <div className="cell-sub" style={{ marginTop: 4 }}>
                  {(e.deliverables || []).filter(Boolean).length} deliverable(s) · {(e.acceptance || []).filter(Boolean).length} acceptance criteria
                </div>
              </dd>

              <dt>Timeline</dt>
              <dd>
                {e.start || "—"} → {e.ongoing ? "Ongoing" : e.end || "—"}
                {e.timezone && <div className="cell-sub">{e.timezone}</div>}
              </dd>

              <dt>Assigned Team</dt>
              <dd>
                Hiring Manager: {hiringManagerName() || "Unassigned"} · Recruiters: {form.recruiters.length} assigned
              </dd>
            </div>
          </div>
        </div>

        {footerSlot}
      </div>
    </section>
  );
}
