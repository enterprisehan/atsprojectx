// Staff: create an Offer Service offer for one of the candidate's applications.
//
// Sends exactly the Java contract — applicationId, salary, currency,
// employmentType, expiresAt. Candidate, job, tenant, creator and status are
// derived by the backend from the application and the session; it re-checks
// everything this form checks.
import React, { useEffect, useMemo, useState } from "react";
import { loadApplicationOptions, PROJECT_TIME_ZONE, toProjectDateTime } from "../../lib/interviewApi.js";
import {
  EMPLOYMENT_TYPE_LABEL,
  offerEmploymentTypes,
  OFFER_STAGE_APPLICATION_STATUSES,
  createOffer,
  describeOfferError,
} from "../../lib/offerApi.js";
import { useJobOptions } from "../../lib/jobOptionsApi.js";
import { Modal } from "../ui/Modal.jsx";
import { SubmitButton } from "../ui/form.jsx";

// Asia/Kolkata has no DST, so its offset is fixed. The expiry is entered as
// project wall-clock time (same convention as interview scheduling) and always
// sent with this explicit offset.
const PROJECT_OFFSET = "+05:30";
const SALARY_PATTERN = /^\d{1,13}(\.\d{1,2})?$/;

const statusLabel = (s) => (s ? s.charAt(0) + s.slice(1).toLowerCase().replace(/_/g, " ") : "");

/** "2026-10-20T18:30" (project wall clock) → "2026-10-20T18:30:00+05:30". */
export function toOffsetDateTime(localValue) {
  return localValue ? `${localValue}:00${PROJECT_OFFSET}` : "";
}

function defaultExpiry() {
  const { date } = toProjectDateTime(new Date(Date.now() + 7 * 86_400_000).toISOString());
  return date ? `${date}T18:00` : "";
}

export function validateOfferForm(form, now = Date.now()) {
  const errors = {};
  if (!form.applicationId) errors.applicationId = "Choose an application";
  const salary = String(form.salary ?? "").trim();
  if (!salary) errors.salary = "Required";
  else if (!SALARY_PATTERN.test(salary)) errors.salary = "A number with at most 13 digits and 2 decimals";
  else if (Number(salary) <= 0) errors.salary = "Must be greater than zero";
  if (!/^[A-Z]{3}$/.test(form.currency || "")) errors.currency = "A 3-letter currency code";
  if (!offerEmploymentTypes().includes(form.employmentType)) errors.employmentType = "Choose an employment type";
  if (!form.expiresAt) errors.expiresAt = "Required";
  else {
    const t = new Date(toOffsetDateTime(form.expiresAt)).getTime();
    if (!Number.isFinite(t)) errors.expiresAt = "Not a valid date and time";
    else if (t <= now) errors.expiresAt = "Must be in the future";
  }
  return errors;
}

export default function CreateOfferModal({ candidateId, applicationId, onClose, onCreated }) {
  const [applications, setApplications] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [form, setForm] = useState({
    applicationId: "", salary: "", currency: "", employmentType: "", expiresAt: defaultExpiry(),
  });
  // Currencies are the tenant's configured options (V20); the first is the default.
  const currencyOptions = useJobOptions(["CURRENCY"]);
  const currencies = currencyOptions.options.CURRENCY || [];
  useEffect(() => {
    if (!form.currency && currencies.length) setForm((f) => (f.currency ? f : { ...f, currency: currencies[0].code }));
  }, [currencies, form.currency]);
  const [touched, setTouched] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState(null);

  useEffect(() => {
    let alive = true;
    loadApplicationOptions(candidateId)
      .then((options) => alive && setApplications(options))
      .catch((err) => alive && setLoadError(describeOfferError(err)));
    return () => { alive = false; };
  }, [candidateId]);

  // A freelancer job's hire takes a rate card, not an offer (the server answers
  // 409 RATE_CARD_TRACK_REQUIRED), so those applications are not offered here.
  const freelancerCount = (applications || []).filter((a) => a.employmentType === "FREELANCER").length;
  const eligible = useMemo(
    () => (applications || []).filter((a) => OFFER_STAGE_APPLICATION_STATUSES.includes(a.status)
      && a.employmentType !== "FREELANCER"),
    [applications]
  );
  const otherCount = (applications || []).length - eligible.length - freelancerCount;
  const selected = eligible.find((a) => a.id === form.applicationId) || null;

  // Pre-select application: use matching applicationId if provided, or the single eligible application
  useEffect(() => {
    if (!form.applicationId && eligible.length) {
      const match = applicationId && eligible.find((a) => String(a.id) === String(applicationId));
      if (match) {
        chooseApplication(match.id);
      } else if (eligible.length === 1) {
        chooseApplication(eligible[0].id);
      }
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [eligible, applicationId]);

  function chooseApplication(id) {
    const app = eligible.find((a) => a.id === id);
    setForm((f) => ({
      ...f,
      applicationId: id,
      employmentType: app && offerEmploymentTypes().includes(app.employmentType) ? app.employmentType : f.employmentType,
    }));
  }

  const set = (key) => (e) => setForm((f) => ({ ...f, [key]: e.target.value }));
  const errors = validateOfferForm(form);

  async function onSubmit(e) {
    e.preventDefault();
    setTouched(true);
    setSubmitError(null);
    if (Object.keys(errors).length) return;
    setSubmitting(true);
    try {
      const offer = await createOffer({
        applicationId: form.applicationId,
        salary: Number(form.salary.trim()),
        currency: form.currency,
        employmentType: form.employmentType,
        expiresAt: toOffsetDateTime(form.expiresAt),
      });
      onCreated(offer);
    } catch (err) {
      setSubmitError(describeOfferError(err));
      setSubmitting(false);
    }
  }

  const err = (key) => (touched && errors[key] ? <div className="field-err">{errors[key]}</div> : null);

  return (
    <Modal
      title="Create offer"
      subtitle="Offer Service"
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          {/* SubmitButton's own disabled={loading} is overridden by this prop, so include submitting. */}
          <SubmitButton loading={submitting} disabled={submitting || !eligible.length}>Save offer</SubmitButton>
        </>
      }
    >
      {loadError ? (
        <div className="field-err" role="alert">{loadError}</div>
      ) : applications === null ? (
        <div className="muted text-sm">Loading applications…</div>
      ) : (
        <>
          <div className="field">
            <label htmlFor="offer-application">Application *</label>
            {eligible.length ? (
              <select id="offer-application" value={form.applicationId} onChange={(e) => chooseApplication(e.target.value)}>
                <option value="">— Select —</option>
                {eligible.map((a) => (
                  <option key={a.id} value={a.id}>{a.jobTitle} — {statusLabel(a.status)}</option>
                ))}
              </select>
            ) : (
              <div className="static-value">No application is at the offer stage.</div>
            )}
            {err("applicationId")}
            <div className="hint">
              Offers can be raised for applications in Selected or Negotiation.
              {otherCount > 0 ? ` ${otherCount} other application${otherCount === 1 ? " is" : "s are"} not at that stage.` : ""}
              {freelancerCount > 0
                ? ` ${freelancerCount} freelancer application${freelancerCount === 1 ? " takes" : "s take"} a rate card instead.`
                : ""}
            </div>
          </div>

          <div className="grid-2">
            <div className="field">
              <label htmlFor="offer-salary">Salary *</label>
              <input
                id="offer-salary"
                inputMode="decimal"
                placeholder="e.g. 2400000"
                className={touched && errors.salary ? "invalid" : ""}
                value={form.salary}
                onChange={set("salary")}
              />
              {err("salary") || <div className="hint">Absolute amount in the chosen currency — not converted.</div>}
            </div>
            <div className="field">
              <label htmlFor="offer-currency">Currency *</label>
              <select id="offer-currency" value={form.currency} onChange={set("currency")}>
                {!form.currency && <option value="">— Select —</option>}
                {currencies.map((c) => <option key={c.code} value={c.code}>{c.label}</option>)}
              </select>
              {err("currency")}
            </div>
          </div>

          <div className="grid-2">
            <div className="field">
              <label htmlFor="offer-employment-type">Employment type *</label>
              <select id="offer-employment-type" value={form.employmentType} onChange={set("employmentType")}>
                <option value="">— Select —</option>
                {offerEmploymentTypes().map((t) => <option key={t} value={t}>{EMPLOYMENT_TYPE_LABEL[t]}</option>)}
              </select>
              {err("employmentType") || (
                <div className="hint">
                  {selected?.employmentType
                    ? `Must be the job's type (${EMPLOYMENT_TYPE_LABEL[selected.employmentType] || selected.employmentType}), or Freelancer.`
                    : "Must match the job's employment type, or be Freelancer."}
                </div>
              )}
            </div>
            <div className="field">
              <label htmlFor="offer-expires">Offer expires *</label>
              <input id="offer-expires" type="datetime-local" value={form.expiresAt} onChange={set("expiresAt")} />
              {err("expiresAt") || <div className="hint">{PROJECT_TIME_ZONE} time.</div>}
            </div>
          </div>

          {submitError && <div className="field-err" role="alert">{submitError}</div>}
        </>
      )}
    </Modal>
  );
}
