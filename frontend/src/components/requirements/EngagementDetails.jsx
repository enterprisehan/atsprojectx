// Read-only freelancer engagement of a job (Job Service V19), for staff (job
// detail) and candidates (application page). It renders only what the server
// sent: the candidate view never contains the budget, payment basis, milestone
// amounts or payment conditions, so nothing commercial can appear there.
// Option labels come from the server (with "(inactive)" for options deactivated
// after the job was saved); nothing is looked up from a hard-coded list.

const optionLabel = (o) => (o ? `${o.label}${o.active === false ? " (inactive)" : ""}` : null);

export default function EngagementDetails({ engagement, className = "" }) {
  if (!engagement) return null;
  const e = engagement;
  const timeline = [e.expectedStartDate, e.engagementOngoing ? "ongoing" : e.expectedEndDate].filter(Boolean).join(" → ");
  const rows = [
    ["Pricing model", optionLabel(e.pricingModel)],
    ["Payment basis", optionLabel(e.paymentBasis)],
    ["Budget quoted", e.budgetUnit?.label],
    ["Engagement type", optionLabel(e.engagementType)],
    ["Hours per week", e.expectedHoursPerWeek != null ? String(e.expectedHoursPerWeek) : null],
    ["Timeline", timeline || null],
    ["Availability", (e.availability || []).map(optionLabel).join(", ") || null],
    ["Availability requirements", e.availabilityNotes],
    ["Timezone overlap", e.timezoneOverlap],
  ].filter(([, v]) => v);

  const list = (title, items) => (items && items.length ? (
    <div style={{ marginTop: 10 }}>
      <strong>{title}</strong>
      <ul style={{ margin: "4px 0 0 18px", listStyle: "disc" }}>
        {items.map((t, i) => <li key={i}>{t}</li>)}
      </ul>
    </div>
  ) : null);

  return (
    <section className={className} aria-label="Freelance engagement">
      <dl className="kv">
        {rows.map(([k, v]) => (
          <div key={k} style={{ display: "contents" }}><dt>{k}</dt><dd>{v}</dd></div>
        ))}
      </dl>
      {e.projectOverview && (
        <div style={{ marginTop: 10 }}>
          <strong>Project overview</strong>
          <div style={{ whiteSpace: "pre-wrap" }}>{e.projectOverview}</div>
        </div>
      )}
      {e.projectScope && (
        <div style={{ marginTop: 10 }}>
          <strong>Scope</strong>
          <div style={{ whiteSpace: "pre-wrap" }}>{e.projectScope}</div>
        </div>
      )}
      {list("Deliverables", e.deliverables)}
      {list("Acceptance criteria", e.acceptanceCriteria)}
      {e.milestones && e.milestones.length > 0 && (
        <div style={{ marginTop: 10 }}>
          <strong>Milestones</strong>
          <ol style={{ margin: "4px 0 0 18px", listStyle: "decimal" }}>
            {e.milestones.map((m) => (
              <li key={m.sequence} data-testid="engagement-milestone">
                {m.description}
                {m.targetDate ? ` — by ${m.targetDate}` : ""}
                {m.percentage != null ? ` · ${m.percentage}%` : ""}
                {m.amount != null ? ` · ${m.amount}` : ""}
                {m.paymentConditions ? ` · ${m.paymentConditions}` : ""}
              </li>
            ))}
          </ol>
        </div>
      )}
    </section>
  );
}
