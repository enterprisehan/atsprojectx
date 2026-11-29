import { useEffect, useState } from "react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { fmtMoney, parseMoney, toAbsCtc } from "../lib/format.js";
import { Badge, CenterLoad } from "../components/ui/primitives.jsx";

// --- HR offer logic, ported 1:1 from the legacy renderBudgetMeter ---
function computeOffer(job, c, mkt) {
  const minVal = job && (job.minSalary ?? job.budget_min);
  const maxVal = job && (job.maxSalary ?? job.budget_max);
  const jb = { lo: toAbsCtc(minVal), hi: toAbsCtc(maxVal) };
  const mk = { lo: +mkt.market_min || 0, mid: +mkt.median || 0, hi: +mkt.market_max || 0 };
  const curCtc = toAbsCtc(c.currentCtc);
  const expCtc = toAbsCtc(c.expectedCtc);

  let rec = mk.mid || (mk.lo + mk.hi) / 2 || expCtc || curCtc * 1.2;
  if (curCtc > 0) rec = Math.max(rec, curCtc * 1.2);
  if (expCtc > 0 && (jb.hi === 0 || expCtc <= jb.hi) && (mk.hi === 0 || expCtc <= mk.hi * 1.05))
    rec = Math.max(rec, expCtc);
  if (jb.hi > 0) rec = Math.min(Math.max(rec, jb.lo || rec), jb.hi);
  rec = Math.round(rec);

  const hikePct = curCtc > 0 ? Math.round(((rec - curCtc) / curCtc) * 100) : null;
  const withinBudget = jb.hi > 0 ? rec <= jb.hi + 1 : null;
  const headroom = jb.hi > 0 ? jb.hi - rec : null;
  const expShort = expCtc > 0 ? expCtc - rec : null;
  const marketPos = mk.hi === 0 ? null
    : rec < mk.lo ? ["Below market", "amber"] : rec > mk.hi ? ["Above market", "amber"]
    : rec >= mk.mid ? ["At/above median", "green"] : ["Within market", "blue"];
  return { jb, mk, curCtc, expCtc, rec, hikePct, withinBudget, headroom, expShort, marketPos };
}

function Tile({ label, val, sub, accent }) {
  return (
    <div className="card" style={{ padding: "13px 15px" }}>
      <div className="muted" style={{ fontSize: 11, fontWeight: 640, textTransform: "uppercase", letterSpacing: ".03em" }}>{label}</div>
      <div className="cell-strong" style={{ fontSize: 17, marginTop: 4, ...(accent ? { color: accent } : {}) }}>{val}</div>
      {sub ? <div className="cell-sub" style={{ marginTop: 2 }}>{sub}</div> : null}
    </div>
  );
}

function BudgetMeter({ job, c, mkt, cur: propCur }) {
  const cur = (job && job.currency) || propCur || "INR";
  const m = computeOffer(job, c, mkt);
  const { jb, mk, curCtc, expCtc, rec, hikePct, withinBudget, headroom, expShort, marketPos } = m;
  const demandColor = { High: "green", Medium: "amber", Low: "red" }[mkt.demand] || "gray";

  const vals = [jb.lo, jb.hi, mk.lo, mk.hi, curCtc, expCtc, rec].filter((n) => n > 0);
  const sMin = Math.min(...vals) * 0.9, sMax = Math.max(...vals) * 1.06;
  const pct = (v) => Math.max(0, Math.min(100, ((v - sMin) / (sMax - sMin)) * 100));
  const mrk = (v, color) => v > 0 ? (
    <div style={{ position: "absolute", top: 6, left: `${pct(v)}%`, transform: "translateX(-50%)", width: 3, height: 26, background: color, borderRadius: 2 }} />
  ) : null;
  const dot = (color, op) => <i style={{ width: 10, height: 10, borderRadius: 3, background: color, opacity: op || 1, display: "inline-block" }} />;

  return (
    <>
      <div style={{ display: "flex", alignItems: "flex-end", gap: 14, marginBottom: 16, flexWrap: "wrap" }}>
        <div>
          <div className="muted" style={{ fontSize: 12 }}>Recommended offer</div>
          <div className="score-big" style={{ fontSize: 36 }}>{cur} {fmtMoney(rec)}</div>
          {hikePct != null && <div className="cell-sub">{hikePct >= 0 ? "+" : ""}{hikePct}% hike over current CTC</div>}
        </div>
        <div className="spacer" />
        <div className="chip-row" style={{ justifyContent: "flex-end" }}>
          <Badge text={`${mkt.demand || "—"} demand`} color={demandColor} />
          {withinBudget === true ? <Badge text="Within budget" color="green" /> : withinBudget === false ? <Badge text="Over budget" color="red" /> : null}
          {marketPos ? <Badge text={marketPos[0]} color={marketPos[1]} /> : null}
        </div>
      </div>

      <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit,minmax(150px,1fr))", gap: 12, marginBottom: 18 }}>
        <Tile label="Current CTC" val={curCtc ? cur + " " + fmtMoney(curCtc) : "—"} />
        <Tile label="Expected CTC" val={expCtc ? cur + " " + fmtMoney(expCtc) : "—"}
          sub={expShort == null ? "" : expShort <= 0 ? "✓ can be met" : `short by ${cur} ${fmtMoney(expShort)}`}
          accent={expShort != null && expShort > 0 ? "var(--warning)" : ""} />
        <Tile label="Job budget" val={jb.hi ? `${cur} ${fmtMoney(jb.lo)}–${fmtMoney(jb.hi)}` : "not set"}
          sub={headroom == null ? "" : headroom >= 0 ? `headroom ${cur} ${fmtMoney(headroom)}` : `over by ${cur} ${fmtMoney(-headroom)}`} />
      </div>

      <div className="muted" style={{ display: "flex", justifyContent: "space-between", fontSize: 11 }}>
        <span>{cur} {fmtMoney(sMin)}</span><span>{cur} {fmtMoney(sMax)}</span>
      </div>
      <div style={{ position: "relative", height: 40, margin: "6px 0 2px" }}>
        <div style={{ position: "absolute", top: 16, left: 0, right: 0, height: 8, background: "var(--surface-2)", borderRadius: 5 }} />
        {mk.hi > 0 && <div style={{ position: "absolute", top: 15, height: 10, borderRadius: 5, background: "var(--violet)", opacity: 0.3, left: `${pct(mk.lo)}%`, width: `${Math.max(2, pct(mk.hi) - pct(mk.lo))}%` }} />}
        {jb.hi > 0 && <div style={{ position: "absolute", top: 18, height: 4, borderRadius: 3, background: "var(--info)", opacity: 0.85, left: `${pct(jb.lo)}%`, width: `${Math.max(2, pct(jb.hi) - pct(jb.lo))}%` }} />}
        {mrk(curCtc, "var(--text-faint)")}{mrk(expCtc, "var(--warning)")}{mrk(rec, "var(--success)")}
      </div>
      <div className="chip-row" style={{ gap: 16, fontSize: 12, color: "var(--text-muted)", marginBottom: 12 }}>
        {mk.hi > 0 && <span style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>{dot("var(--violet)", 0.4)} Market {fmtMoney(mk.lo)}–{fmtMoney(mk.hi)}</span>}
        {jb.hi > 0 && <span style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>{dot("var(--info)")} Budget {fmtMoney(jb.lo)}–{fmtMoney(jb.hi)}</span>}
        {curCtc > 0 && <span style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>{dot("var(--text-faint)")} Current {fmtMoney(curCtc)}</span>}
        {expCtc > 0 && <span style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>{dot("var(--warning)")} Expected {fmtMoney(expCtc)}</span>}
        <span style={{ display: "inline-flex", alignItems: "center", gap: 6 }}>{dot("var(--success)")} Offer {fmtMoney(rec)}</span>
      </div>

      <div className="card" style={{ padding: "12px 14px", background: "var(--surface-2)", border: "none" }}>
        <div className="cell-strong" style={{ fontSize: 13, marginBottom: 4 }}>HR recommendation</div>
        <div className="muted" style={{ fontSize: 12.5, lineHeight: 1.6 }}>
          Offer <strong>{cur} {fmtMoney(rec)}</strong>{hikePct != null ? ` (a ${hikePct}% hike)` : ""}
          {withinBudget === false ? <>, which is <span style={{ color: "var(--danger)" }}>above the job budget — needs approval</span></> : jb.hi ? ", within the job budget" : ""}
          {marketPos ? `, and ${marketPos[0].toLowerCase()}` : ""}.{" "}
          {expShort != null && expShort > 0 ? `Candidate expects ${cur} ${fmtMoney(expCtc)} — expect negotiation.` : expCtc ? "Meets the candidate's expectation." : ""}
        </div>
        <div className="muted" style={{ fontSize: 12, marginTop: 8, lineHeight: 1.6 }}>🤖 {mkt.insight || ""}</div>
      </div>
    </>
  );
}

export default function SalaryModal({ id, jobId: propJobId, job: propJob, onClose }) {
  const toast = useToast();
  const [ctx, setCtx] = useState(null);   // { c, role, location, currency }
  const [selectedJob, setSelectedJob] = useState(propJob || null);
  const [availableJobs, setAvailableJobs] = useState(propJob ? [propJob] : []);
  const [loadingJobs, setLoadingJobs] = useState(false);
  const [mkt, setMkt] = useState(undefined); // undefined=loading, null/obj=result
  const [mktError, setMktError] = useState(null);

  const loadJobs = async () => {
    if (availableJobs.length > 1 || loadingJobs) return;
    setLoadingJobs(true);
    try {
      const res = await api.get("/jobs?size=100");
      const list = res?.data?.items || (Array.isArray(res?.data) ? res?.data : []) || [];
      setAvailableJobs((prev) => {
        const map = new Map(prev.map((j) => [String(j.id), j]));
        list.forEach((j) => map.set(String(j.id), j));
        return Array.from(map.values());
      });
    } catch (e) {
      console.warn("Failed to load jobs list", e);
    } finally {
      setLoadingJobs(false);
    }
  };

  useEffect(() => {
    let alive = true;
    (async () => {
      let c;
      let initialJob = propJob || null;
      try {
        c = (await api.get(`/candidates/${id}`)).data;
      } catch (err) { toast(err.message, "err"); onClose(); return; }
      if (!alive) return;

      if (!initialJob && propJobId) {
        try {
          const res = await api.get(`/jobs/${propJobId}`);
          initialJob = res?.data || res || null;
          if (alive && initialJob) {
            setSelectedJob(initialJob);
            setAvailableJobs((prev) => (prev.some((x) => String(x.id) === String(initialJob.id)) ? prev : [initialJob, ...prev]));
          }
        } catch {
          // ignore error if job cannot be loaded
        }
      }

      const role = c.position || (initialJob && (initialJob.title || initialJob.role)) || "Candidate";
      const location = (initialJob && initialJob.location) || c.currentJobLocation || c.preferredJobLocation || "India";
      const currency = (initialJob && initialJob.currency) || parseMoney(initialJob && (initialJob.minSalary ?? initialJob.budget_min)).cur || "INR";
      setCtx({ c, role, location, currency });
      try {
        const r = (await api.post("/ai/market-salary", {
          role, skills: c.skills, experience: c.experience, location, current_ctc: c.currentCtc, currency,
        })).data;
        if (alive) setMkt(r);
      } catch (err) { if (alive) setMktError(err); }
    })();
    return () => { alive = false; };
  }, [id, propJobId, propJob]);

  if (!ctx) return <div className="modal"><div className="modal-body"><CenterLoad /></div></div>;
  const { c, role, location, currency } = ctx;
  const effectiveCur = (selectedJob && selectedJob.currency) || currency || "INR";

  return (
    <div className="modal modal-lg">
      <div className="modal-head">
        <h3>💰 Salary insight — {c.name}</h3>
        <div className="spacer" />
        <button className="btn btn-sm btn-ghost" onClick={onClose}>✕</button>
      </div>
      <div className="modal-body">
        <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", gap: 12, flexWrap: "wrap", marginBottom: 16 }}>
          <dl className="kv" style={{ margin: 0 }}>
            <dt>Role</dt><dd>{role} · {location} · {c.experience || "—"} yrs</dd>
            <dt>Skills</dt><dd>{c.skills || "—"}</dd>
          </dl>
          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <label style={{ fontSize: 12, fontWeight: 600, color: "var(--text-muted)", whiteSpace: "nowrap" }}>
              Target Job:
            </label>
            <select
              className="input input-sm"
              style={{ minWidth: 220, fontSize: 12, padding: "5px 8px" }}
              value={selectedJob?.id || ""}
              onFocus={loadJobs}
              onClick={loadJobs}
              onChange={(e) => {
                const found = availableJobs.find((j) => String(j.id) === e.target.value);
                setSelectedJob(found || null);
              }}
            >
              <option value="">{selectedJob ? "— None (clear budget) —" : "— Select job to compare budget —"}</option>
              {availableJobs.map((j) => {
                const title = j.title || j.role || `Job #${j.id}`;
                const minS = j.minSalary ?? j.budget_min;
                const maxS = j.maxSalary ?? j.budget_max;
                const budgetHint = maxS ? ` (${j.currency || "INR"} ${fmtMoney(toAbsCtc(minS))}–${fmtMoney(toAbsCtc(maxS))})` : "";
                return (
                  <option key={j.id} value={j.id}>
                    {title}{budgetHint}
                  </option>
                );
              })}
            </select>
          </div>
        </div>

        {mktError ? (
          <div className="card"><div className="empty"><div className="big">⚠</div>{mktError.message}</div></div>
        ) : mkt === undefined ? (
          <div className="center-load" style={{ padding: 24 }}><span className="loader" /> Fetching market trend…</div>
        ) : mkt.available === false || mkt.message ? (
          <div className="muted">{mkt.message || "Market data unavailable."}</div>
        ) : (
          <BudgetMeter job={selectedJob} c={c} mkt={mkt} cur={effectiveCur} />
        )}
      </div>
      <div className="modal-foot"><button className="btn" onClick={onClose}>Close</button></div>
    </div>
  );
}
