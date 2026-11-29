import { useEffect, useMemo, useState } from "react";
import { api, toUserOptions, unwrap } from "../lib/api.js";
import { fromEngagement, toEngagementPayload } from "../lib/freelancerEngagement.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";
import { CenterLoad } from "../components/ui/primitives.jsx";

export default function AssignRecruitersModal({ job, onClose }) {
  const toast = useToast();
  const [jobData, setJobData] = useState(null);
  const [options, setOptions] = useState(null);
  const [hmOptions, setHmOptions] = useState(null);
  const [checked, setChecked] = useState(() => new Set());
  const [hiringManager, setHiringManager] = useState("");
  const [query, setQuery] = useState("");
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    const q = job.department ? `?department=${encodeURIComponent(job.department)}` : "";
    Promise.all([
      api.get(`/jobs/${job.id}`).then(unwrap).catch(() => job),
      api.get(`/users/recruiter-options${q}`).then(toUserOptions).catch(() => toUserOptions(null)),
      api.get(`/users/hiring-manager-options${q}`).then(toUserOptions).catch(() => toUserOptions(null)),
    ]).then(([jobRes, recOptions, hmOpts]) => {
      const fullJob = jobRes || job;
      setJobData(fullJob);
      setOptions(recOptions);
      setHmOptions(hmOpts);

      const initialRecruiterIds = Array.isArray(fullJob.recruiters)
        ? fullJob.recruiters.map((r) => r.recruiterUserId ?? r.id ?? r).filter((id) => id != null)
        : [];
      setChecked(new Set(initialRecruiterIds.map(Number)));
      setHiringManager(fullJob.hiringManagerUserId ? String(fullJob.hiringManagerUserId) : "");
    });
  }, [job.id]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (options?.options || []).filter((o) => !q || `${o.name} @${o.username}`.toLowerCase().includes(q));
  }, [options, query]);

  if (options === null || hmOptions === null || jobData === null) {
    return <div className="modal"><div className="modal-body"><CenterLoad /></div></div>;
  }

  const toggle = (id) => setChecked((prev) => {
    const next = new Set(prev);
    const numId = Number(id);
    next.has(numId) ? next.delete(numId) : next.add(numId);
    return next;
  });

  const selectVisible = (on) => setChecked((prev) => {
    const next = new Set(prev);
    filtered.forEach((o) => {
      if (o.active !== false && o.is_active !== false && o.id != null) {
        on ? next.add(Number(o.id)) : next.delete(Number(o.id));
      }
    });
    return next;
  });

  async function onSubmit(e) {
    e.preventDefault();
    setLoading(true);
    const hmId = Number(hiringManager);
    const payload = {
      client: jobData.client || "",
      title: jobData.title || job.role || "",
      description: jobData.description || "",
      department: jobData.department || null,
      hiringManagerUserId: Number.isInteger(hmId) && hmId > 0 ? hmId : null,
      recruiterUserIds: [...checked].map(Number).filter((n) => Number.isInteger(n) && n > 0),
      location: jobData.location || "",
      employmentType: jobData.employmentType || "FULL_TIME",
      workMode: jobData.workMode || "REMOTE",
      minExperienceYears: jobData.minExperienceYears,
      maxExperienceYears: jobData.maxExperienceYears,
      minSalary: jobData.minSalary,
      maxSalary: jobData.maxSalary,
      currency: jobData.currency,
      shiftTimings: jobData.shiftTimings,
      noticePeriod: jobData.noticePeriod,
      contractDurationMonths: jobData.contractDurationMonths,
      jobDuration: jobData.jobDuration,
      numberOfPositions: jobData.numberOfPositions || 1,
      responsibilities: jobData.responsibilities,
      mustHave: jobData.mustHave,
      niceToHave: jobData.niceToHave,
      requiredSkills: jobData.requiredSkills || [],
      preferredSkills: jobData.preferredSkills || [],
      interviewRounds: jobData.interviewRounds || [],
      jdDocumentId: jobData.jdDocumentId ?? null,
      applicationQuestions: jobData.applicationQuestions ?? null,
      engagement:
        jobData.employmentType === "FREELANCER" && jobData.engagement
          ? toEngagementPayload(fromEngagement(jobData.engagement))
          : null,
    };

    try {
      await api.put(`/jobs/${job.id}`, payload);
      toast("Assignments saved");
      emit(EVT.JOBS);
      onClose();
    } catch (err) {
      toast(err.message, "err");
      setLoading(false);
    }
  }

  const empty = !options.options.length;
  return (
    <Modal
      title={`Assign recruiters & hiring manager — #${job.id} ${jobData.title || job.role || ""}`}
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>Save assignment</SubmitButton>
        </>
      }
    >
      <div className="field" style={{ marginBottom: 18 }}>
        <label>Hiring manager{jobData.department ? ` — ${jobData.department}` : ""}</label>
        <select value={hiringManager} onChange={(e) => setHiringManager(e.target.value)}>
          <option value="">— Unassigned —</option>
          {hmOptions.options.map((o) => (
            <option key={o.id || o.username} value={o.id} disabled={o.active === false || o.is_active === false}>
              {o.name} (@{o.username}){o.active === false || o.is_active === false ? " · inactive" : ""}
            </option>
          ))}
        </select>
        {!hmOptions.options.length && (
          <div className="muted" style={{ fontSize: 12.5, marginTop: 4 }}>
            No hiring manager accounts yet.
          </div>
        )}
        {hmOptions.options.length > 0 && !hmOptions.matched_department && (
          <div className="muted" style={{ fontSize: 12.5, marginTop: 4 }}>
            No hiring managers are tagged as {jobData.department} yet — showing everyone.
          </div>
        )}
      </div>

      <label style={{ display: "block", marginBottom: 4 }}>Recruiters{jobData.department ? ` — ${jobData.department}` : ""}</label>
      {!empty && !options.matched_department && (
        <div className="muted" style={{ fontSize: 12.5, marginBottom: 8 }}>
          No recruiters are tagged as {jobData.department} yet — showing everyone.
        </div>
      )}
      {empty ? (
        <div className="empty"><div className="big">◆</div>No recruiters yet. Create recruiter accounts first.</div>
      ) : (
        <>
          <div className="search" style={{ maxWidth: "none", marginBottom: 10 }}>
            <span className="ico">⌕</span>
            <input placeholder="Search recruiters by name or @username…" autoComplete="off"
              value={query} onChange={(e) => setQuery(e.target.value)} />
          </div>
          <div className="toolbar" style={{ margin: "0 0 8px" }}>
            <button type="button" className="btn btn-sm" onClick={() => selectVisible(true)}>Select all</button>
            <button type="button" className="btn btn-sm" onClick={() => selectVisible(false)}>Clear</button>
            <div className="spacer" />
            <span className="muted">{checked.size} selected</span>
          </div>
          <div style={{ maxHeight: 320, overflow: "auto" }}>
            {filtered.length ? filtered.map((o) => (
              <label key={o.id || o.username} style={{ display: "flex", alignItems: "center", gap: 10, padding: "9px 4px", borderBottom: "1px solid var(--border)", cursor: "pointer" }}>
                <input type="checkbox" style={{ width: "auto" }}
                  checked={checked.has(Number(o.id))} disabled={o.active === false || o.is_active === false}
                  onChange={() => toggle(o.id)} />
                <div>
                  <div className="cell-strong">{o.name}</div>
                  <div className="cell-sub">@{o.username}{o.active === false || o.is_active === false ? " · inactive" : ""}</div>
                </div>
              </label>
            )) : <div className="muted" style={{ padding: "16px 4px" }}>No recruiters match your search.</div>}
          </div>
        </>
      )}
    </Modal>
  );
}
