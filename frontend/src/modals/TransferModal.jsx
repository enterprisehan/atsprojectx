import { useEffect, useState } from "react";
import { api, toUserOptions } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";

export default function TransferModal({ onClose }) {
  const toast = useToast();
  const [recs, setRecs] = useState([]);
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [loaded, setLoaded] = useState([]);
  const [loadingList, setLoadingList] = useState(false);
  const [checked, setChecked] = useState(() => new Set());
  const [moveAll, setMoveAll] = useState(false);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    api.get("/users/recruiter-options").then((r) => setRecs(toUserOptions(r).options)).catch(() => {});
  }, []);

  useEffect(() => {
    let alive = true;
    setChecked(new Set()); setMoveAll(false);
    if (!from) { setLoaded([]); return; }
    setLoadingList(true);
    api.get(`/candidates/by-recruiter/${encodeURIComponent(from)}`)
      .then((r) => { if (alive) setLoaded(r.data || []); })
      .catch(() => { if (alive) setLoaded([]); })
      .finally(() => { if (alive) setLoadingList(false); });
    return () => { alive = false; };
  }, [from]);

  const selectedCount = moveAll ? loaded.length : checked.size;
  const canSave = !!from && !!to && selectedCount > 0;

  function toggle(id, on) {
    setMoveAll(false);
    setChecked((prev) => { const n = new Set(prev); on ? n.add(id) : n.delete(id); return n; });
  }
  function toggleAll(on) {
    setMoveAll(on);
    setChecked(on ? new Set(loaded.map((c) => c.id)) : new Set());
  }

  async function onSubmit(e) {
    e.preventDefault();
    if (from === to) { toast("Pick two different recruiters", "err"); return; }
    setSaving(true);
    const ids = moveAll ? null : [...checked];
    try {
      // CandidateTransferRequest binds camelCase; ids === null moves every candidate.
      const res = await api.post("/candidates/transfer", { fromRecruiter: from, toRecruiter: to, ids });
      toast(res.message || "Transferred");
      emit(EVT.CANDIDATES);
      onClose();
    } catch (err) { toast(err.message, "err"); setSaving(false); }
  }

  const opts = (sel) => recs.map((r) => <option key={r.username} value={r.name}>{r.name} (@{r.username})</option>);

  return (
    <Modal
      title="Transfer Candidates"
      subtitle="Reassign a recruiter's candidates to another recruiter"
      onClose={onClose}
      large
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={saving} disabled={!canSave}>Transfer</SubmitButton>
        </>
      }
    >
      <div className="grid-2">
        <div className="field"><label>From recruiter</label>
          <select value={from} onChange={(e) => setFrom(e.target.value)}><option value="">Select…</option>{opts()}</select></div>
        <div className="field"><label>To recruiter</label>
          <select value={to} onChange={(e) => setTo(e.target.value)}><option value="">Select…</option>{opts()}</select></div>
      </div>
      <div style={{ display: "flex", alignItems: "center", margin: "6px 0 8px" }}>
        <strong style={{ fontSize: 12, textTransform: "uppercase", letterSpacing: ".03em" }}>Candidates</strong>
        <div className="spacer" />
        <span className="muted" style={{ fontSize: 12, marginRight: 10 }}>
          {loaded.length ? `${selectedCount} of ${loaded.length} selected` : ""}
        </span>
        <label style={{ display: "inline-flex", alignItems: "center", gap: 6, fontSize: 12.5, fontWeight: 600, cursor: "pointer" }}>
          <input type="checkbox" style={{ width: "auto" }} checked={moveAll} onChange={(e) => toggleAll(e.target.checked)} /> Move all
        </label>
      </div>
      <div className="card card-pad" style={{ maxHeight: 300, overflow: "auto" }}>
        {!from ? (
          <p className="muted" style={{ margin: 0 }}>Select a source recruiter to load their candidates.</p>
        ) : loadingList ? (
          <p className="muted" style={{ margin: 0 }}><span className="loader" /> Loading…</p>
        ) : !loaded.length ? (
          <p className="muted" style={{ margin: 0 }}>No candidates assigned to {from}.</p>
        ) : (
          loaded.map((c) => (
            <label key={c.id} style={{ display: "flex", alignItems: "center", gap: 10, padding: "7px 4px", borderBottom: "1px solid var(--border)" }}>
              <input type="checkbox" style={{ width: "auto" }} checked={moveAll || checked.has(c.id)} onChange={(e) => toggle(c.id, e.target.checked)} />
              <div style={{ flex: 1 }}>
                <span className="cell-strong">{c.name}</span> <span className="cell-sub">· {c.position || "—"} · {c.status || ""}</span>
              </div>
            </label>
          ))
        )}
      </div>
    </Modal>
  );
}
