import { useEffect, useState } from "react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";

/**
 * Fires the ATS -> HRMS / Freelancer Portal hire handoff for an ACCEPTED offer.
 *
 * This is the step that was missing from the UI: accepting an offer only sets
 * offer.status = "Accepted", it does not move the person anywhere. Onboarding
 * is a separate, explicit action because the employment type chosen here is the
 * routing key -- "Freelancer" goes to the Portal, everything else to HRMS -- and
 * it is usually agreed during negotiation, after the offer already exists.
 *
 * POST /offers/{id}/onboard is idempotent on the receiving side, so re-clicking
 * after a timeout cannot create a duplicate employee.
 */
export default function OnboardModal({ offer, candidate, onClose, onDone }) {
  const toast = useToast();
  const [types, setTypes] = useState([]);
  const [type, setType] = useState(offer.employment_type || "");
  const [loading, setLoading] = useState(false);
  const [result, setResult] = useState(null);

  useEffect(() => {
    api.get("/offers/employment-types")
      .then((r) => setTypes(r.data || []))
      .catch(() => setTypes(["Full Time", "Part Time", "Contract", "Consultant", "Intern", "Freelancer"]));
  }, []);

  const target = type === "Freelancer" ? "Freelancer Portal" : "HRMS";

  async function onSubmit(e) {
    e.preventDefault();
    if (!type) { toast("Pick an employment type", "err"); return; }
    setLoading(true);
    try {
      const r = await api.post(`/offers/${offer.id}/onboard`, { employment_type: type });
      const h = r.data?.handoff || {};
      setResult({
        ok: true,
        target: h.target === "freelancer" ? "Freelancer Portal" : "HRMS",
        reference: h.reference,
        created: h.created,
        detail: h.detail,
      });
      toast(`Onboarded to ${h.target === "freelancer" ? "Freelancer Portal" : "HRMS"}`);
      emit(EVT.CANDIDATES);
      onDone?.();
    } catch (err) {
      // The peer's own rejection reason (unknown type, unreachable, duplicate)
      // comes through here -- surface it rather than a generic failure.
      setResult({ ok: false, detail: err.message });
      toast(err.message, "err");
    } finally {
      setLoading(false);
    }
  }

  if (result) {
    return (
      <Modal
        title={result.ok ? "Hire transferred" : "Onboarding failed"}
        onClose={onClose}
        footer={<button type="button" className="btn btn-primary" onClick={onClose}>Done</button>}
      >
        {result.ok ? (
          <div style={{ lineHeight: 1.7 }}>
            <p><strong>{candidate.name}</strong> was sent to <strong>{result.target}</strong>.</p>
            <dl className="kv">
              <dt>Reference in {result.target}</dt><dd>{result.reference || "—"}</dd>
              <dt>Record</dt><dd>{result.created ? "Newly created" : "Already existed (idempotent — no duplicate)"}</dd>
            </dl>
            <p className="cell-sub" style={{ marginTop: 10 }}>{result.detail}</p>
          </div>
        ) : (
          <div style={{ lineHeight: 1.7 }}>
            <p className="cell-sub" style={{ color: "var(--danger)" }}>{result.detail}</p>
            <p className="cell-sub" style={{ marginTop: 10 }}>
              The offer is unchanged and this is safe to retry once the cause is fixed.
            </p>
          </div>
        )}
      </Modal>
    );
  }

  return (
    <Modal
      title={`Onboard — ${candidate.name}`}
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>Onboard to {target}</SubmitButton>
        </>
      }
    >
      <p className="cell-sub" style={{ marginBottom: 14 }}>
        This transfers the hire to another application. The employment type decides where:
        <strong> Freelancer</strong> goes to the Freelancer Portal, everything else to HRMS.
      </p>
      <div className="field">
        <label>Employment type</label>
        <select name="employment_type" value={type} onChange={(e) => setType(e.target.value)} required>
          <option value="" disabled>Select…</option>
          {types.map((t) => <option key={t} value={t}>{t}</option>)}
        </select>
      </div>
      {type && (
        <p className="cell-sub" style={{ marginTop: 4 }}>
          → Routes to <strong>{target}</strong>.
        </p>
      )}
    </Modal>
  );
}
