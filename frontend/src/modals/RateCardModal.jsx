// Rate cards for one candidate — list, raise, edit, issue, withdraw (Offer
// Service, migration plan Batch 2).
//
// The card's shape follows its EMPLOYMENT TYPE, because a freelancer's card and
// a payroll hire's card are different commercial documents:
//
//   Freelancer  → hourly / daily / weekly / fixed, invoiced through the
//                 Freelancer Portal against approved hours, so a billable-hours
//                 ceiling is mandatory on every time-based basis.
//   Payroll     → monthly salary or a fixed engagement total, run by HRMS
//                 regardless of hours, so there is no cap to set.
//
// The rules are NOT reimplemented here — /rate-cards/card-rules serves them, so
// the form and the server validator cannot drift. That matters more than usual:
// billingType crosses into the Freelancer Portal, which validates it against
// its own copy of the vocabulary and rejects anything it does not know.
//
// Where a new card goes (Spec v1.0 - two hiring flows):
//   Freelancer job -> the card is raised directly on the application (Selected
//                     or Negotiation stage); there is no offer. Type FREELANCER.
//   Legacy         -> under one of the candidate's ACCEPTED offers, inheriting
//                     that offer's employment type.
// Either way the type is shown, not asked. Same limits as the server: one live
// card per application (freelancer) or per offer (legacy), and one card under
// negotiation per candidate.
import { useEffect, useMemo, useState } from "react";
import { AlertTriangle, CheckCircle2 } from "lucide-react";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { fmtDateTime } from "../lib/format.js";
import { EMPLOYMENT_TYPE_LABEL, OFFER_STAGE_APPLICATION_STATUSES, listCandidateOffers } from "../lib/offerApi.js";
import { loadApplicationOptions } from "../lib/interviewApi.js";
import { api, unwrap } from "../lib/api.js";
import { useJobOptions } from "../lib/jobOptionsApi.js";
import {
  acceptRateCardOnBehalf, createRateCard, getRateCardRules, listCandidateRateCards,
  requestRateCardRevisionOnBehalf, sendRateCard, updateRateCard, withdrawRateCard,
} from "../lib/rateCardApi.js";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";
import { Badge, CenterLoad } from "../components/ui/primitives.jsx";


// What the single `rate` figure is called on each basis. One number in the
// column; the label is the only thing that says what it measures.
const RATE_LABEL = {
  HOURLY: "Hourly rate", DAILY: "Day rate", WEEKLY: "Weekly rate",
  MONTHLY: "Monthly salary", FIXED: "Fixed engagement fee",
};
const CARD_STATUS_COLOR = {
  DRAFT: "gray", SENT: "blue", ACCEPTED: "green",
  REVISION_REQUESTED: "amber", WITHDRAWN: "red",
};
// Statuses in which staff may still change the terms (mirrors
// RateCardRules.EDITABLE).
const EDITABLE = ["DRAFT", "REVISION_REQUESTED"];
// Cards that hold their offer's single slot (mirrors RateCardRules.LIVE).
const LIVE = ["DRAFT", "SENT", "REVISION_REQUESTED", "ACCEPTED"];
// Cards still being negotiated, at most one per candidate across offers
// (mirrors RateCardRules.NEGOTIATING).
const NEGOTIATING = ["DRAFT", "SENT", "REVISION_REQUESTED"];
const WITHDRAWABLE = ["DRAFT", "SENT", "REVISION_REQUESTED"];

// Newest accepted first; the list order is the fallback when timestamps tie or are missing.
const byNewestAcceptance = (a, b) =>
  (Date.parse(b.acceptedAt || b.createdAt) || 0) - (Date.parse(a.acceptedAt || a.createdAt) || 0);

const BLANK = {
  billingType: "", currency: "", rate: "",
  maxHours: "", role: "", project: "", startDate: "", endDate: "", notes: "",
};

const typeLabel = (t) => EMPLOYMENT_TYPE_LABEL[t] || t || "Type not stated";

// What the server (V12) requires before a card can be shown to the candidate;
// null when it can be sent. Edits use the head's terms, so this reads the card.
const missingForSend = (card) => {
  const missing = [!card.role && "a role", !card.startDate && "a start date"].filter(Boolean);
  return missing.length ? `Add ${missing.join(" and ")} (Edit terms) before sending.` : null;
};

export default function RateCardModal({ candidate, applicationId, onClose }) {
  const toast = useToast();
  // Currencies are the tenant's configured options (V20, decision D1); the first is the default.
  const currencyOptions = useJobOptions(["CURRENCY"]);
  const currencies = (currencyOptions.options.CURRENCY || []).map((c) => c.code);
  const defaultCurrency = currencies[0] || "";
  const [rules, setRules] = useState(null);
  const [cards, setCards] = useState(null);
  // The candidate's ACCEPTED offers, newest first: a card can only be raised under one.
  const [acceptedOffers, setAcceptedOffers] = useState([]);
  // The candidate's freelancer-job applications at the offer stage: a card can be raised on one directly.
  const [freelancerApps, setFreelancerApps] = useState([]);
  // Where a new card is being written, fixed when the form opens:
  // { kind: "application", application } or { kind: "offer", offer }.
  const [newTarget, setNewTarget] = useState(null);
  const [error, setError] = useState(null);
  const [form, setForm] = useState(BLANK);
  const [editing, setEditing] = useState(null);
  const [showForm, setShowForm] = useState(false);
  const [saving, setSaving] = useState(false);
  const [busyId, setBusyId] = useState(null);

  const load = async () => {
    try {
      setCards(await listCandidateRateCards(candidate.id));
    } catch (err) { setError(err); }
  };

  useEffect(() => {
    (async () => {
      try {
        setRules(await getRateCardRules());
      } catch (err) { setError(err); }
      try {
        const offers = await listCandidateOffers(candidate.id);
        setAcceptedOffers(offers.filter((o) => o.status === "ACCEPTED").sort(byNewestAcceptance));
      } catch { /* the form explains that an accepted offer is needed */ }
      try {
        const apps = await loadApplicationOptions(candidate.id);
        setFreelancerApps(apps.filter((a) => a.employmentType === "FREELANCER"
          && OFFER_STAGE_APPLICATION_STATUSES.includes(a.status)));
      } catch { /* no direct target; the legacy path still works */ }
      await load();
    })();
  }, [candidate.id]);

  // --- rules-driven derivation ------------------------------------------
  // New card: FREELANCER on an application, else its offer's type. Edit: the card's own type.
  const employmentType = editing
    ? editing.employmentType
    : newTarget?.kind === "application" ? "FREELANCER" : newTarget?.offer?.employmentType || "";
  const typeRule = rules?.byEmploymentType?.[employmentType];
  const allowedBases = typeRule?.billingTypes || [];
  const category = typeRule?.category || "";
  const isFreelance = category === "freelance";
  const capRequired = isFreelance && (rules?.capRequiredFor || []).includes(form.billingType);
  const autoInvoiceable = (rules?.autoInvoiceable || []).includes(form.billingType);

  // A card under negotiation blocks any new one; otherwise the newest accepted
  // offer without a live card of its own is the one a new card goes under.
  const negotiatingCard = useMemo(
    () => (cards || []).find((c) => NEGOTIATING.includes(c.status)),
    [cards]
  );
  // Freelancer application first (the one this panel was opened for, if any),
  // then the legacy accepted-offer path.
  const raiseTarget = useMemo(() => {
    const live = (cards || []).filter((c) => LIVE.includes(c.status));
    const takenApps = new Set(live.filter((c) => !c.offerId).map((c) => String(c.applicationId)));
    const openApps = freelancerApps.filter((a) => !takenApps.has(String(a.id)));
    const app = openApps.find((a) => String(a.id) === String(applicationId)) || openApps[0];
    if (app) return { kind: "application", application: app };
    const takenOffers = new Set(live.map((c) => c.offerId).filter(Boolean));
    const offer = acceptedOffers.find((o) => !takenOffers.has(o.id));
    return offer ? { kind: "offer", offer } : null;
  }, [cards, acceptedOffers, freelancerApps, applicationId]);

  // Requirement budget and over-budget state
  const [jobDetails, setJobDetails] = useState(null);
  const [allowOverBudget, setAllowOverBudget] = useState(false);
  const [overBudgetReason, setOverBudgetReason] = useState("");

  const budgetMin = jobDetails?.minSalary ?? jobDetails?.budget_min ?? null;
  const budgetMax = jobDetails?.maxSalary ?? jobDetails?.budget_max ?? null;
  const budgetUnit =
    jobDetails?.budgetUnit ||
    jobDetails?.engagement?.budgetUnit?.label ||
    jobDetails?.engagement?.budgetUnit?.code ||
    null;

  const errors = useMemo(() => {
    const e = {};
    if (!form.billingType) e.billingType = "Required";
    else if (allowedBases.length && !allowedBases.includes(form.billingType)) {
      e.billingType = `Not available for ${typeLabel(employmentType)}`;
    }
    const rate = Number(form.rate);
    if (String(form.rate).trim() === "") e.rate = "Required";
    else if (!Number.isFinite(rate) || rate <= 0) e.rate = "Enter a positive amount";
    else if (budgetMax != null && rate > Number(budgetMax) && !allowOverBudget) {
      e.rate = `Exceeds requirement budget of ${form.currency || "INR"} ${Number(budgetMax).toLocaleString("en-IN")}. Check "Allow exceeding requirement budget" to grant this exception.`;
    }
    if (capRequired) {
      const h = Number(form.maxHours);
      if (String(form.maxHours).trim() === "") e.maxHours = "Required — it caps what can be invoiced";
      else if (!Number.isInteger(h) || h <= 0) e.maxHours = "Whole hours, 1 or more";
    }
    if (!form.role.trim()) e.role = "Required";
    if (form.startDate && form.endDate && form.endDate < form.startDate) {
      e.endDate = "Cannot be earlier than the start date";
    }
    return e;
  }, [form, allowedBases, capRequired, employmentType, budgetMax, allowOverBudget]);
  const valid = Object.keys(errors).length === 0;

  // --- actions ----------------------------------------------------------
  function set(key, value) {
    setForm((f) => {
      const next = { ...f, [key]: value };
      if (key === "billingType") next.maxHours = "";
      return next;
    });
  }

  // Where the billing basis was pre-filled from (the job's configured pricing model), if anywhere.
  const [prefillSource, setPrefillSource] = useState(null);

  async function openNew() {
    setForm({
      ...BLANK,
      currency: raiseTarget?.offer?.currency || defaultCurrency,
      role: candidate.position || "",
      project: candidate.client || "",
    });
    setNewTarget(raiseTarget);
    setEditing(null);
    setPrefillSource(null);
    setJobDetails(null);
    setAllowOverBudget(false);
    setOverBudgetReason("");
    setShowForm(true);
    // Freelancer card: pre-select the billing basis mapped to the job's pricing
    // model (configured per option by Admin). Only a basis the server allows for
    // freelancer cards is used, and staff can change it.
    const jid = raiseTarget?.kind === "application" ? raiseTarget.application.jobId : raiseTarget?.offer?.jobId;
    if (jid) {
      try {
        const job = unwrap(await api.get(`/jobs/${encodeURIComponent(jid)}`));
        if (job) {
          setJobDetails(job);
          const pricing = job?.engagement?.pricingModel;
          const basis = pricing?.attributes?.rateCardBillingType;
          const allowed = rules?.byEmploymentType?.FREELANCER?.billingTypes || [];
          if (basis && allowed.includes(basis)) {
            setForm((f) => (f.billingType ? f : { ...f, billingType: basis, maxHours: "" }));
            setPrefillSource(pricing.label);
          }
          const jobCur = job.currency || (job.engagement?.budgetUnit && job.currency);
          if (jobCur) {
            setForm((f) => ({ ...f, currency: !f.currency || f.currency === defaultCurrency ? jobCur : f.currency }));
          }
          if (job.title) {
            setForm((f) => ({ ...f, role: f.role || job.title }));
          }
          if (job.client) {
            setForm((f) => ({ ...f, project: f.project || job.client }));
          }
        }
      } catch { /* no prefill; staff choose the basis */ }
    }
  }

  async function openEdit(card) {
    setForm({
      billingType: card.billingType || "",
      currency: card.currency || defaultCurrency,
      rate: card.rate ?? "",
      maxHours: card.maxHours ?? "",
      role: card.role || "", project: card.project || "",
      startDate: card.startDate || "", endDate: card.endDate || "",
      notes: card.notes || "",
    });
    setEditing(card);
    setPrefillSource(null);
    setJobDetails(null);
    setAllowOverBudget(true); // already existing card
    setOverBudgetReason("");
    setShowForm(true);

    const jid = card.jobId || (raiseTarget?.kind === "application" ? raiseTarget.application.jobId : null);
    if (jid) {
      try {
        const job = unwrap(await api.get(`/jobs/${encodeURIComponent(jid)}`));
        if (job) setJobDetails(job);
      } catch { /* ignore */ }
    }
  }

  async function save(e) {
    e.preventDefault();
    if (!valid) { toast("Please fix the highlighted fields", "err"); return; }
    setSaving(true);

    let finalNotes = form.notes ? form.notes.trim() : null;
    if (budgetMax != null && Number(form.rate) > Number(budgetMax) && allowOverBudget) {
      const reasonText = overBudgetReason.trim() ? ` Reason: ${overBudgetReason.trim()}` : "";
      const exceptionTag = `[Budget Exception: Rate ${form.currency || "INR"} ${form.rate} exceeds requirement max budget ${budgetMax}.${reasonText}]`;
      finalNotes = finalNotes ? `${finalNotes}\n${exceptionTag}` : exceptionTag;
    }

    const terms = {
      billingType: form.billingType,
      currency: form.currency,
      rate: String(form.rate).trim(),
      role: form.role.trim() || null,
      project: form.project.trim() || null,
      startDate: form.startDate || null,
      endDate: form.endDate || null,
      notes: finalNotes,
    };
    // Omitted entirely unless the basis calls for it: the server rejects a cap
    // on a basis that has none, which is the behaviour we want to respect here.
    if (capRequired) terms.maxHours = parseInt(form.maxHours, 10);

    try {
      if (editing) await updateRateCard(editing.id, terms);
      else if (newTarget.kind === "application") {
        await createRateCard({ ...terms, applicationId: newTarget.application.id, candidateId: candidate.id });
      } else {
        await createRateCard({ ...terms, offerId: newTarget.offer.id, candidateId: candidate.id });
      }
      toast(editing ? "Rate card updated" : "Rate card created");
      setShowForm(false);
      setEditing(null);
      await load();
      emit(EVT.CANDIDATES);
    } catch (err) { toast(err.message, "err"); }
    finally { setSaving(false); }
  }

  async function act(card, action) {
    if (action === "withdraw") {
      const reason = window.prompt("Why is this rate card being withdrawn?");
      if (!reason || !reason.trim()) return;
      return run(card, () => withdrawRateCard(card.id, reason.trim()), "Rate card withdrawn");
    }
    if (action === "send") {
      if (missingForSend(card)) { toast(missingForSend(card), "err"); return undefined; }
      return run(card, () => sendRateCard(card.id), "Rate card marked as sent");
    }
    if (action === "accept") {
      if (!window.confirm("Record that the candidate accepted these terms?")) return;
      return run(card, () => acceptRateCardOnBehalf(card.id), "Acceptance recorded");
    }
    if (action === "revision") {
      const notes = window.prompt("What did the candidate ask to change?");
      if (!notes || !notes.trim()) return;
      return run(card, () => requestRateCardRevisionOnBehalf(card.id, notes.trim()), "Revision recorded");
    }
    return undefined;
  }

  async function run(card, fn, okMsg) {
    setBusyId(card.id);
    try { await fn(); toast(okMsg); await load(); emit(EVT.CANDIDATES); }
    catch (err) { toast(err.message, "err"); }
    finally { setBusyId(null); }
  }

  // --- render -----------------------------------------------------------
  if (error) {
    return (
      <Modal title="Rate cards" onClose={onClose} large
        footer={<button className="btn" onClick={onClose}>Close</button>}>
        <div className="empty"><div className="big">⚠</div>{error.message || "Failed to load"}</div>
      </Modal>
    );
  }
  if (!rules || cards === null) {
    return <Modal title="Rate cards" onClose={onClose} large><CenterLoad /></Modal>;
  }

  const money = (c) => `${c.currency} ${Number(c.rate).toLocaleString("en-IN")}`;
  const canRaise = !showForm && !negotiatingCard && !!raiseTarget;

  return (
    <Modal
      title={`Rate cards — ${candidate.name}`}
      subtitle={candidate.status || ""}
      onClose={onClose}
      large
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Close</button>
          {canRaise && (
            <button type="button" className="btn btn-primary" onClick={openNew}>＋ New rate card</button>
          )}
        </>
      }
    >
      {/* ---- existing cards ---- */}
      {cards.length === 0 && !showForm && (
        <div className="empty" style={{ padding: "28px 20px" }}>
          <div className="big">▤</div>
          {raiseTarget
            ? "No rate card yet."
            : "No rate card yet. For a freelancer job, a card is raised on the application once it reaches"
            + " the Selected or Negotiation stage; other jobs take an offer instead."}
        </div>
      )}

      {cards.map((c) => (
        <div key={c.id} className="card card-pad rc-card">
          <div className="chip-row">
            <Badge text={c.status.replace(/_/g, " ")} color={CARD_STATUS_COLOR[c.status] || "gray"} />
            <span className="badge gray">v{c.version}</span>
            <Badge text={typeLabel(c.employmentType)} color={c.category === "freelance" ? "violet" : "blue"} />
            <span className="badge gray">{c.billingType}</span>
            {c.binding && <Badge text="Binding" color="green" />}
            <div className="spacer" />
            <strong>{money(c)}</strong>
          </div>
          <dl className="kv rc-kv">
            <dt>Role / project</dt><dd>{c.role || "—"}{c.project ? ` · ${c.project}` : ""}</dd>
            <dt>Period</dt><dd>{c.startDate || "—"} → {c.endDate || "open"}</dd>
            {c.maxHours != null && <><dt>Hours cap</dt><dd>{c.maxHours} h</dd></>}
            <dt>Raised by</dt><dd>{c.createdByName || "—"} · {fmtDateTime(c.createdAt)}</dd>
            {c.sentAt && <><dt>Sent</dt><dd>{fmtDateTime(c.sentAt)}</dd></>}
            {c.acceptedAt && <><dt>Accepted</dt><dd>{fmtDateTime(c.acceptedAt)}</dd></>}
            {c.revisionNotes && <><dt>Revision asked</dt><dd>{c.revisionNotes}</dd></>}
            {c.withdrawnReason && <><dt>Withdrawn</dt><dd>{c.withdrawnReason}</dd></>}
            {c.notes && <><dt>Notes</dt><dd>{c.notes}</dd></>}
          </dl>
          <div className="chip-row" style={{ marginTop: 12 }}>
            {EDITABLE.includes(c.status) && (
              <>
                <button className="btn btn-sm" disabled={busyId === c.id} onClick={() => openEdit(c)}>Edit terms</button>
                <button className="btn btn-sm btn-primary" disabled={busyId === c.id || !!missingForSend(c)}
                  title={missingForSend(c) || undefined} onClick={() => act(c, "send")}>
                  {c.status === "REVISION_REQUESTED" ? `Reissue as v${c.version + 1}` : "Mark as sent"}
                </button>
              </>
            )}
            {c.status === "SENT" && (
              <>
                <button
                  type="button"
                  className="btn btn-sm"
                  onClick={async () => {
                    const link = c.publicReviewUrl || `${window.location.origin}/candidate/applications/${c.applicationId || applicationId}`;
                    try {
                      await navigator.clipboard.writeText(link);
                      toast("Candidate review link copied to clipboard!");
                    } catch {
                      toast("Review link: " + link);
                    }
                  }}
                >
                  Copy review link
                </button>
                <button
                  type="button"
                  className="btn btn-sm"
                  onClick={() => {
                    const link = c.publicReviewUrl || `${window.location.origin}/candidate/applications/${c.applicationId || applicationId}`;
                    const candEmail = candidate?.email || "";
                    const candName = candidate?.name || "Candidate";
                    const roleTitle = c.role || candidate?.position || "Consulting Role";
                    const subject = encodeURIComponent(`Consulting Rate Card & Commercial Terms — ${roleTitle}`);
                    const body = encodeURIComponent(
                      `Hello ${candName},\n\nYour consulting rate card has been issued. Please review and confirm your commercial terms using the link below:\n\n${link}\n\nAgreed Rate: ${c.currency || "INR"} ${Number(c.rate || 0).toLocaleString("en-IN")}/${c.billingType?.toLowerCase() || "hour"}\n\nBest regards,\nTalent Acquisition Team`
                    );
                    window.open(`mailto:${candEmail}?subject=${subject}&body=${body}`, "_blank");
                  }}
                >
                  Email to freelancer
                </button>
                <button className="btn btn-sm" disabled={busyId === c.id} onClick={() => act(c, "accept")}>Record acceptance</button>
                <button className="btn btn-sm" disabled={busyId === c.id} onClick={() => act(c, "revision")}>Record revision request</button>
              </>
            )}
            {WITHDRAWABLE.includes(c.status) && (
              <button className="btn btn-sm btn-danger" disabled={busyId === c.id} onClick={() => act(c, "withdraw")}>Withdraw</button>
            )}
          </div>
          {EDITABLE.includes(c.status) && missingForSend(c) && (
            <div className="hint warn" style={{ marginTop: 6 }}>{missingForSend(c)}</div>
          )}
        </div>
      ))}

      {/* ---- create / edit form ---- */}
      {showForm && (
        <form className="card card-pad rc-card" onSubmit={save} noValidate>
          <h4 style={{ marginBottom: 4 }}>{editing ? `Edit terms — v${editing.version}` : "New rate card"}</h4>
          <p className="hint" style={{ marginBottom: 14 }}>
            {!editing && newTarget?.kind === "application"
              ? `Freelancer hiring for ${newTarget.application.jobTitle}: this card is the hiring agreement, so no offer is needed. `
              : ""}
            {!editing && newTarget?.kind === "offer" && newTarget.offer.jobTitle
              ? `Under the accepted offer for ${newTarget.offer.jobTitle}. `
              : ""}
            The employment type decides which billing bases are available and whether an hours cap applies.
          </p>

          <div className="grid-2">
            <div className="field">
              <label>Employment type</label>
              <div className="static-value">{typeLabel(employmentType)}{category ? ` (${category})` : ""}</div>
              <div className="hint">
                {isFreelance
                  ? "Freelancer — paid through the Freelancer Portal against approved hours."
                  : "Payroll — salary run by HRMS, not billed by the hour."}
                {editing || newTarget?.kind !== "application" ? " Carried over from the offer." : " Set by the job."}
              </div>
            </div>
            <div className="field">
              <label>Billing basis *</label>
              <div className="pillset">
                {allowedBases.map((b) => (
                  <button type="button" key={b} className={`pill${form.billingType === b ? " on" : ""}`}
                    onClick={() => set("billingType", b)}>{b}</button>
                ))}
              </div>
              {errors.billingType && form.billingType ? <div className="field-err">{errors.billingType}</div> : null}
              {!editing && prefillSource && (
                <div className="hint">Pre-filled from the job's pricing model ({prefillSource}). Change it if needed.</div>
              )}
              {isFreelance && form.billingType && (
                <div className={`hint${autoInvoiceable ? "" : " warn"}`}>
                  {autoInvoiceable
                    ? "The Freelancer Portal can raise invoices from this basis automatically."
                    : "The Portal cannot price this basis on its own — invoices for it are raised manually."}
                </div>
              )}
            </div>
          </div>

          {/* Requirement Budget Banner */}
          {(budgetMin != null || budgetMax != null) && (
            <div className="card p-3 my-3 bg-primary/5 border border-primary/20 rounded-xl space-y-2">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <div className="text-[10px] font-bold uppercase tracking-wider text-primary flex items-center gap-1.5">
                    <span>Requirement Budget</span>
                    {jobDetails?.title && <span className="text-text-muted font-normal">({jobDetails.title})</span>}
                  </div>
                  <div className="text-sm font-bold text-text mt-0.5">
                    {form.currency || "INR"}{" "}
                    {budgetMin != null && budgetMax != null
                      ? `${Number(budgetMin).toLocaleString("en-IN")} – ${Number(budgetMax).toLocaleString("en-IN")}`
                      : budgetMax != null
                        ? `Up to ${Number(budgetMax).toLocaleString("en-IN")}`
                        : `From ${Number(budgetMin).toLocaleString("en-IN")}`}
                    {budgetUnit ? <span className="text-xs font-normal text-text-muted"> / {budgetUnit.toLowerCase()}</span> : ""}
                  </div>
                </div>

                <div className="flex items-center gap-1.5">
                  {budgetMin != null && (
                    <button
                      type="button"
                      className="px-2 py-1 text-xs font-medium rounded-lg border border-border bg-surface hover:bg-surface-2 text-text transition-colors"
                      onClick={() => set("rate", String(budgetMin))}
                    >
                      Use Min ({budgetMin})
                    </button>
                  )}
                  {budgetMin != null && budgetMax != null && (
                    <button
                      type="button"
                      className="px-2 py-1 text-xs font-medium rounded-lg border border-border bg-surface hover:bg-surface-2 text-text transition-colors"
                      onClick={() => set("rate", String(Math.round((Number(budgetMin) + Number(budgetMax)) / 2)))}
                    >
                      Use Mid ({Math.round((Number(budgetMin) + Number(budgetMax)) / 2)})
                    </button>
                  )}
                  {budgetMax != null && (
                    <button
                      type="button"
                      className="px-2 py-1 text-xs font-medium rounded-lg border border-border bg-surface hover:bg-surface-2 text-text transition-colors"
                      onClick={() => set("rate", String(budgetMax))}
                    >
                      Use Max ({budgetMax})
                    </button>
                  )}
                </div>
              </div>
            </div>
          )}

          <div className="grid-3">
            <div className="field">
              <label>Currency</label>
              <select value={form.currency} onChange={(e) => set("currency", e.target.value)}>
                {(currencies.includes(form.currency) || !form.currency ? currencies : [form.currency, ...currencies])
                  .map((c) => <option key={c} value={c}>{c}</option>)}
              </select>
            </div>
            <div className="field">
              <label>{RATE_LABEL[form.billingType] || "Rate"} *</label>
              <input className={errors.rate ? "invalid" : ""} inputMode="decimal" placeholder="e.g. 1200"
                value={form.rate} onChange={(e) => set("rate", e.target.value.replace(/[^\d.]/g, ""))} />
              {errors.rate ? <div className="field-err">{errors.rate}</div> : null}
              {budgetMax != null && Number(form.rate) > 0 && Number(form.rate) <= Number(budgetMax) && (
                <div className="hint text-emerald-600 dark:text-emerald-400 mt-1 flex items-center gap-1">
                  <CheckCircle2 className="w-3.5 h-3.5 shrink-0" />
                  <span>Within requirement budget ({form.currency || "INR"} {budgetMin != null ? `${Number(budgetMin).toLocaleString("en-IN")} – ` : ""}{Number(budgetMax).toLocaleString("en-IN")})</span>
                </div>
              )}
            </div>
            {capRequired ? (
              <div className="field">
                <label>Max billable hours *</label>
                <input className={errors.maxHours ? "invalid" : ""} inputMode="numeric" placeholder="e.g. 160"
                  value={form.maxHours} onChange={(e) => set("maxHours", e.target.value.replace(/\D/g, ""))} />
                {errors.maxHours
                  ? <div className="field-err">{errors.maxHours}</div>
                  : <div className="hint">Ceiling on what can ever be invoiced against this card.</div>}
              </div>
            ) : (
              <div className="field">
                <label>Max billable hours</label>
                <div className="static-value">
                  {category === "payroll" ? "Not applicable to payroll" : "Not applicable to this basis"}
                </div>
              </div>
            )}
          </div>

          {/* Over Budget Notice & Exception Option */}
          {budgetMax != null && Number(form.rate) > Number(budgetMax) && (
            <div className="p-3 my-2 rounded-xl border border-amber-500/30 bg-amber-500/10 text-xs space-y-2">
              <div className="flex items-center gap-2 font-semibold text-amber-700 dark:text-amber-400">
                <AlertTriangle className="w-4 h-4 shrink-0 text-amber-600 dark:text-amber-400" />
                <span>
                  Rate exceeds requirement budget (Max: {form.currency || "INR"} {Number(budgetMax).toLocaleString("en-IN")})
                </span>
              </div>
              <p className="text-[11px] text-text-muted">
                In rare cases, higher commercial rates can be granted to the freelancer with approved justification.
              </p>
              <label className="flex items-center gap-2 cursor-pointer font-semibold text-text pt-0.5">
                <input
                  type="checkbox"
                  checked={allowOverBudget}
                  onChange={(e) => setAllowOverBudget(e.target.checked)}
                  className="rounded border-border text-primary focus:ring-primary"
                />
                <span>Allow exceeding requirement budget (rare exception)</span>
              </label>
              {allowOverBudget && (
                <div className="pt-1">
                  <input
                    type="text"
                    value={overBudgetReason}
                    onChange={(e) => setOverBudgetReason(e.target.value)}
                    placeholder="Reason for rate exception (e.g. specialized niche skill, urgent delivery, client approved)..."
                    className="w-full text-xs p-2 rounded-lg border border-border bg-surface text-text placeholder:text-text-faint focus:outline-none focus:ring-1 focus:ring-primary"
                  />
                </div>
              )}
            </div>
          )}

          <div className="grid-2">
            <div className="field">
              <label>Role on the card *</label>
              <input className={errors.role ? "invalid" : ""} value={form.role}
                placeholder="e.g. Senior Annotator, Batch QA"
                onChange={(e) => set("role", e.target.value)} />
              {errors.role ? <div className="field-err">{errors.role}</div> : null}
            </div>
            <div className="field">
              <label>Project / client</label>
              <input value={form.project} onChange={(e) => set("project", e.target.value)} />
            </div>
            <div className="field">
              <label>Start date</label>
              <input type="date" value={form.startDate} onChange={(e) => set("startDate", e.target.value)} />
              <div className="hint">Needed before the card can be sent.</div>
            </div>
            <div className="field">
              <label>End date</label>
              <input type="date" className={errors.endDate ? "invalid" : ""} value={form.endDate}
                onChange={(e) => set("endDate", e.target.value)} />
              {errors.endDate ? <div className="field-err">{errors.endDate}</div> : null}
            </div>
          </div>

          <div className="field">
            <label>Notes</label>
            <textarea rows={3} value={form.notes} onChange={(e) => set("notes", e.target.value)}
              placeholder="Anything the candidate should see alongside the figures…" />
          </div>

          <div className="chip-row">
            <button type="button" className="btn" onClick={() => { setShowForm(false); setEditing(null); }}>Cancel</button>
            <SubmitButton loading={saving}>{editing ? "Save terms" : "Create draft"}</SubmitButton>
          </div>
        </form>
      )}
    </Modal>
  );
}
