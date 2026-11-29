import React, { useMemo } from "react";

export default function FreelancerTimelineStep({
  eng,
  setEng,
  opts,
  showErr,
  errors,
  blur,
  stepNumber = 5,
  footerSlot,
}) {
  const upd = (key, value) => setEng({ ...eng, [key]: value });
  const err = (key) => (showErr(key) ? <div className="field-err">{errors[key]}</div> : null);
  const cls = (key) => (showErr(key) ? "invalid" : "");

  const choices = (category, selected) => {
    const active = opts.options[category] || [];
    const extra = (Array.isArray(selected) ? selected : [selected])
      .filter(Boolean)
      .filter((code) => !active.some((o) => o.code === code))
      .map((code) => opts.byCode(category, code))
      .filter(Boolean);
    return [...active, ...extra];
  };

  // Helper calculating duration from start and end dates (Correction 2: visual duration resolution without unpersisted DB columns)
  const computedDuration = useMemo(() => {
    if (eng.ongoing) return "Ongoing engagement (flexible end date)";
    if (!eng.start || !eng.end) return null;
    const s = new Date(eng.start);
    const e = new Date(eng.end);
    const diffTime = e.getTime() - s.getTime();
    if (diffTime < 0) return "Invalid date range (end is before start)";
    const diffDays = Math.ceil(diffTime / (1000 * 60 * 60 * 24));
    const weeks = Math.round(diffDays / 7);
    const months = (diffDays / 30.4).toFixed(1);
    return `Estimated Duration: ~${diffDays} days (${weeks} weeks · approx. ${months} months)`;
  }, [eng.start, eng.end, eng.ongoing]);

  return (
    <section className="card form-section" aria-label="Timeline and availability">
      <header>
        <span className="sec-no">{stepNumber}</span>
        <div>
          <h3>Timeline &amp; availability</h3>
          <p className="muted">When the work runs, timezone alignment, and reachability requirements.</p>
        </div>
      </header>
      <div className="sec-body">
        <div className="grid-3">
          <div className="field">
            <label htmlFor="eng-start">Expected start date *</label>
            <input
              id="eng-start"
              type="date"
              data-fk="eng_start"
              className={cls("eng_start")}
              value={eng.start}
              onChange={(e) => upd("start", e.target.value)}
              onBlur={() => blur("eng_start")}
            />
            {err("eng_start")}
          </div>

          <div className="field">
            <label htmlFor="eng-end">Expected end date</label>
            <input
              id="eng-end"
              type="date"
              data-fk="eng_end"
              className={cls("eng_end")}
              value={eng.end}
              disabled={eng.ongoing}
              onChange={(e) => upd("end", e.target.value)}
              onBlur={() => blur("eng_end")}
            />
            <label style={{ display: "flex", gap: 6, alignItems: "center", marginTop: 6, cursor: "pointer" }}>
              <input
                type="checkbox"
                checked={eng.ongoing}
                onChange={(e) => {
                  setEng({ ...eng, ongoing: e.target.checked, end: e.target.checked ? "" : eng.end });
                  blur("eng_end");
                }}
              />
              Ongoing (no fixed end date)
            </label>
            {err("eng_end")}
          </div>

          <div className="field">
            <label htmlFor="eng-tz">Timezone overlap</label>
            <input
              id="eng-tz"
              value={eng.timezone}
              placeholder="e.g. 4h overlap with IST"
              onChange={(e) => upd("timezone", e.target.value)}
            />
            <div className="hint">Core collaboration window across timezones.</div>
          </div>
        </div>

        {computedDuration && (
          <div className="hint ok" style={{ marginBottom: 14 }}>
            📅 <strong>{computedDuration}</strong>
          </div>
        )}

        <div className="field">
          <label>Availability{opts.category("AVAILABILITY")?.requiredForFreelancer ? " *" : ""}</label>
          <div className="pillset" data-fk="eng_availability" tabIndex={-1}>
            {choices("AVAILABILITY", eng.availability).map((o) => {
              const on = eng.availability.includes(o.code);
              return (
                <button
                  type="button"
                  key={o.code}
                  className={`pill${on ? " on" : ""}`}
                  onClick={() =>
                    upd(
                      "availability",
                      on ? eng.availability.filter((c) => c !== o.code) : [...eng.availability, o.code]
                    )
                  }
                >
                  {o.label}{o.active ? "" : " (inactive)"}
                </button>
              );
            })}
          </div>
          {err("eng_availability")}
        </div>

        <div className="field">
          <label htmlFor="eng-avail-notes">Availability notes</label>
          <input
            id="eng-avail-notes"
            value={eng.availabilityNotes}
            placeholder="e.g. Weekly sync call on Mondays, reachable via Slack"
            onChange={(e) => upd("availabilityNotes", e.target.value)}
          />
          <div className="hint">Meeting cadence and reachability expectations.</div>
        </div>

        {footerSlot}
      </div>
    </section>
  );
}

