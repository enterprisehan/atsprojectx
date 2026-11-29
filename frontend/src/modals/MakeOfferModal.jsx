// Raise an offer against a candidate.
//
// The employment type is asked HERE, not only at onboard. It is agreed during
// negotiation in practice, it is the routing key for the hire handoff
// (Freelancer → Freelancer Portal, everything else → HRMS), and it decides
// what the rest of the form asks for:
//
//   payroll     → an annual CTC. Nothing else.
//   Freelancer  → an indicative engagement value, PLUS the complete Freelancer
//                 Rate Card (billing basis, rate, currency, cap, dates). The
//                 candidate reviews and accepts both together as ONE Offer
//                 Package — there is no separate Rate Card acceptance step
//                 downstream, so the binding terms must be captured here.
//
// The rate-card rules (which bases are legal, whether a cap is required) are
// NOT re-implemented here — /rate-cards/card-rules serves them, same as
// RateCardModal, so the two forms can never drift apart on what is legal for
// a Freelancer engagement.
import { useEffect, useMemo, useState } from "react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";

const CURRENCIES = ["INR", "USD", "GBP", "EUR"];
// Mirrors app.domain.employment_types._PORTAL_TYPES — the one type that routes
// to the Freelancer Portal instead of HRMS payroll.
const FREELANCE_TYPES = ["Freelancer"];

const RATE_LABEL = {
  HOURLY: "Hourly rate", DAILY: "Day rate", WEEKLY: "Weekly rate",
  MONTHLY: "Monthly salary", FIXED: "Fixed engagement fee",
};

const BLANK_RATE_CARD = {
  billing_type: "", currency: "INR", rate: "", max_hours: "",
  start_date: "", end_date: "", notes: "",
};

export default function MakeOfferModal({ candidate: c, onClose, onCreated }) {
  const toast = useToast();
  const [types, setTypes] = useState([]);
  const [rules, setRules] = useState(null);
  const [employmentType, setEmploymentType] = useState("");
  const [currency, setCurrency] = useState("INR");
  const [amount, setAmount] = useState("");
  const [notes, setNotes] = useState("");
  const [rateCard, setRateCard] = useState(BLANK_RATE_CARD);
  const [loading, setLoading] = useState(false);
  const [touched, setTouched] = useState(false);
  const [rcTouched, setRcTouched] = useState(false);

  useEffect(() => {
    api.get("/offers/employment-types")
      .then((r) => setTypes(r.data || []))
      .catch(() => { /* the field stays optional; onboard can still set it */ });
    api.get("/rate-cards/card-rules")
      .then((r) => setRules(r.data))
      .catch(() => { /* the freelancer section just won't validate client-side */ });
  }, []);

  const isFreelance = FREELANCE_TYPES.includes(employmentType);
  const amountLabel = isFreelance ? "Indicative engagement value" : "Amount (annual CTC)";
  const amountNum = Number(amount);
  const amountError = String(amount).trim() === ""
    ? "Required"
    : (!Number.isFinite(amountNum) || amountNum <= 0 ? "Enter a positive amount" : "");

  const allowedBases = rules?.by_employment_type?.["Freelancer"]?.billing_types || [];
  const capRequired = isFreelance && (rules?.cap_required_for || []).includes(rateCard.billing_type);

  const rcErrors = useMemo(() => {
    if (!isFreelance) return {};
    const e = {};
    if (!rateCard.billing_type) e.billing_type = "Required";
    const rate = Number(rateCard.rate);
    if (String(rateCard.rate).trim() === "") e.rate = "Required";
    else if (!Number.isFinite(rate) || rate <= 0) e.rate = "Enter a positive amount";
    if (capRequired) {
      const h = Number(rateCard.max_hours);
      if (String(rateCard.max_hours).trim() === "") e.max_hours = "Required — it caps what can be invoiced";
      else if (!Number.isInteger(h) || h <= 0) e.max_hours = "Whole hours, 1 or more";
    }
    if (rateCard.start_date && rateCard.end_date && rateCard.end_date < rateCard.start_date) {
      e.end_date = "Cannot be earlier than the start date";
    }
    return e;
  }, [isFreelance, rateCard, capRequired]);

  function setRc(key, value) {
    setRateCard((f) => {
      const next = { ...f, [key]: value };
      if (key === "billing_type") next.max_hours = "";
      return next;
    });
  }

  async function onSubmit(e) {
    e.preventDefault();
    setTouched(true);
    setRcTouched(true);
    if (amountError) { toast("Enter a valid amount", "err"); return; }
    if (isFreelance && Object.keys(rcErrors).length > 0) {
      toast("Please fix the highlighted Rate Card fields", "err");
      return;
    }
    setLoading(true);
    try {
      const payload = {
        candidate_id: c.id,
        amount: amountNum,
        currency,
        notes: notes.trim() || null,
        employment_type: employmentType || null,
      };
      if (isFreelance) {
        payload.rate_card = {
          billing_type: rateCard.billing_type,
          currency: rateCard.currency,
          rate: String(rateCard.rate).trim(),
          role: c.position || null,
          project: c.client || null,
          start_date: rateCard.start_date || null,
          end_date: rateCard.end_date || null,
          notes: rateCard.notes.trim() || null,
        };
        if (capRequired) payload.rate_card.max_hours = parseInt(rateCard.max_hours, 10);
      }
      await api.post("/offers", payload);
      toast("Offer created");
      emit(EVT.CANDIDATES);
      onCreated?.();
      onClose();
    } catch (err) { toast(err.message, "err"); setLoading(false); }
  }

  return (
    <Modal
      title={`Make offer — ${c.name}`}
      onClose={onClose}
      onSubmit={onSubmit}
      large={isFreelance}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>Create offer</SubmitButton>
        </>
      }
    >
      <div className="field">
        <label>Employment type</label>
        <select value={employmentType} onChange={(e) => setEmploymentType(e.target.value)}>
          <option value="">— Not settled yet —</option>
          {types.map((t) => <option key={t} value={t}>{t}</option>)}
        </select>
        <div className="hint">
          {isFreelance
            ? "Freelancer — routes to the Freelancer Portal on hire. The candidate reviews and accepts the Rate Card below together with the offer."
            : employmentType
              ? "Payroll — routes to HRMS on hire."
              : "Can be settled later, but it decides what the rest of this form asks for."}
        </div>
      </div>

      <div className="grid-2">
        <div className="field">
          <label>Currency</label>
          <select value={currency} onChange={(e) => setCurrency(e.target.value)}>
            {CURRENCIES.map((x) => <option key={x} value={x}>{x}</option>)}
          </select>
        </div>
        <div className="field">
          <label>{amountLabel} *</label>
          <input
            className={touched && amountError ? "invalid" : ""}
            inputMode="decimal"
            placeholder={isFreelance ? "e.g. 1200000" : "e.g. 2400000"}
            value={amount}
            onChange={(e) => setAmount(e.target.value.replace(/[^\d.]/g, ""))}
            onBlur={() => setTouched(true)}
          />
          {touched && amountError
            ? <div className="field-err">{amountError}</div>
            : <div className="hint">
                {isFreelance
                  ? "Indicative total for the engagement — the binding rate is the Rate Card below."
                  : "Absolute annual figure, not lakhs."}
              </div>}
        </div>
      </div>

      {isFreelance && (
        <div className="card card-pad" style={{ marginTop: 4, marginBottom: 4 }}>
          <h4 style={{ marginBottom: 4 }}>Freelancer Rate Card</h4>
          <p className="hint" style={{ marginBottom: 14 }}>
            These are the binding engagement terms. The candidate sees them inside the
            offer and accepting the offer accepts these terms too — there is no separate
            rate-card acceptance step.
          </p>

          <div className="grid-2">
            <div className="field">
              <label>Billing basis *</label>
              {allowedBases.length ? (
                <div className="pillset">
                  {allowedBases.map((b) => (
                    <button type="button" key={b} className={`pill${rateCard.billing_type === b ? " on" : ""}`}
                      onClick={() => setRc("billing_type", b)}>{b}</button>
                  ))}
                </div>
              ) : (
                <select value={rateCard.billing_type} onChange={(e) => setRc("billing_type", e.target.value)}>
                  <option value="">— Select —</option>
                  <option value="HOURLY">HOURLY</option>
                  <option value="DAILY">DAILY</option>
                  <option value="WEEKLY">WEEKLY</option>
                  <option value="FIXED">FIXED</option>
                </select>
              )}
              {rcTouched && rcErrors.billing_type ? <div className="field-err">{rcErrors.billing_type}</div> : null}
            </div>
            <div className="field">
              <label>Currency</label>
              <select value={rateCard.currency} onChange={(e) => setRc("currency", e.target.value)}>
                {CURRENCIES.map((x) => <option key={x} value={x}>{x}</option>)}
              </select>
            </div>
          </div>

          <div className="grid-3">
            <div className="field">
              <label>{RATE_LABEL[rateCard.billing_type] || "Rate"} *</label>
              <input
                className={rcTouched && rcErrors.rate ? "invalid" : ""}
                inputMode="decimal" placeholder="e.g. 1200"
                value={rateCard.rate}
                onChange={(e) => setRc("rate", e.target.value.replace(/[^\d.]/g, ""))}
              />
              {rcTouched && rcErrors.rate ? <div className="field-err">{rcErrors.rate}</div> : null}
            </div>
            {capRequired ? (
              <div className="field">
                <label>Maximum hours *</label>
                <input
                  className={rcTouched && rcErrors.max_hours ? "invalid" : ""}
                  inputMode="numeric" placeholder="e.g. 160"
                  value={rateCard.max_hours}
                  onChange={(e) => setRc("max_hours", e.target.value.replace(/\D/g, ""))}
                />
                {rcTouched && rcErrors.max_hours
                  ? <div className="field-err">{rcErrors.max_hours}</div>
                  : <div className="hint">Ceiling on what can ever be invoiced.</div>}
              </div>
            ) : (
              <div className="field">
                <label>Maximum hours</label>
                <div className="static-value">Not applicable to this basis</div>
              </div>
            )}
            <div className="field" />
          </div>

          <div className="grid-2">
            <div className="field">
              <label>Engagement start date</label>
              <input type="date" value={rateCard.start_date} onChange={(e) => setRc("start_date", e.target.value)} />
            </div>
            <div className="field">
              <label>Engagement end date</label>
              <input type="date" className={rcTouched && rcErrors.end_date ? "invalid" : ""}
                value={rateCard.end_date} onChange={(e) => setRc("end_date", e.target.value)} />
              {rcTouched && rcErrors.end_date ? <div className="field-err">{rcErrors.end_date}</div> : null}
            </div>
          </div>

          <div className="field">
            <label>Billing / invoice terms</label>
            <textarea rows={2} value={rateCard.notes} onChange={(e) => setRc("notes", e.target.value)}
              placeholder="Anything the candidate should see alongside the rate…" />
          </div>
        </div>
      )}

      <div className="field">
        <label>Notes</label>
        <textarea rows={3} value={notes} onChange={(e) => setNotes(e.target.value)} />
      </div>
    </Modal>
  );
}
