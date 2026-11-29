import React, { useState, useEffect } from "react";
import { Badge } from "../components/ui/primitives.jsx";
import { isFresherReq, payPeriod, jobStatusLabel, jobStatusColor } from "../lib/constants.js";
import { employmentTypeLabel } from "../lib/employmentTypes.js";
import { api, toUserOptions, unwrap } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { Globe } from "lucide-react";
import EngagementDetails from "../components/requirements/EngagementDetails.jsx";
import { findWorkMode } from "../lib/referenceData.js";

// Work-mode labels come from Job Service's reference data (V20); a legacy label passes through.
const workModeLabel = (key) => findWorkMode(key)?.label || key;

export default function JobDetailModal({ job: initialJob, onClose }) {
  const toast = useToast();
  const [jobData, setJobData] = useState(initialJob);
  const [distributions, setDistributions] = useState([]);
  const [settings, setSettings] = useState(null);
  const [loading, setLoading] = useState(true);
  const [userMap, setUserMap] = useState({});

  const j = jobData || initialJob || {};
  const minExp = j.minExperienceYears ?? j.experience_min;
  const maxExp = j.maxExperienceYears ?? j.experience_max;
  const fresher = isFresherReq(minExp, maxExp);

  const loadDistributions = async () => {
    try {
      const res = await api.get(`/jobs/${j.id}/distributions`);
      setDistributions(res.data || []);
    } catch (err) {
      console.error(err);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (!j.id) return;
    loadDistributions();

    // Fetch full job entity in case list response only provided summary
    api.get(`/jobs/${j.id}`)
      .then(unwrap)
      .then((full) => {
        if (full) setJobData((prev) => ({ ...prev, ...full }));
      })
      .catch(() => {});

    api.get("/settings")
      .then((res) => setSettings(res.data))
      .catch(() => {});

    Promise.all([
      api.get("/users/recruiter-options").then(toUserOptions).catch(() => ({ options: [] })),
      api.get("/users/hiring-manager-options").then(toUserOptions).catch(() => ({ options: [] })),
    ]).then(([rec, hm]) => {
      const map = {};
      [...(rec.options || []), ...(hm.options || [])].forEach((u) => {
        if (u.id != null) map[u.id] = u.name || u.username;
      });
      setUserMap(map);
    });
  }, [j.id]);

  const handlePublish = async (channel) => {
    try {
      await api.post(`/jobs/${j.id}/distributions/publish`, { channels: [channel] });
      toast(`Successfully published to ${channel === "HAN_CAREERS" ? "Han Careers" : "LinkedIn"}`);
      loadDistributions();
    } catch (err) {
      toast(err.message, "err");
    }
  };

  const handleWithdraw = async (channel) => {
    try {
      await api.post(`/jobs/${j.id}/distributions/withdraw`, { channels: [channel] });
      toast(`Successfully withdrawn from ${channel === "HAN_CAREERS" ? "Han Careers" : "LinkedIn"}`);
      loadDistributions();
    } catch (err) {
      toast(err.message, "err");
    }
  };

  const statusKey = j.status;
  const empKey = j.employmentType || j.job_type;
  const modeKey = j.workMode || j.mode;
  const contractMonths = j.contractDurationMonths || j.contract_in_months;

  return (
    <div className="modal modal-lg">
      <div className="modal-head">
        <h3>{(j.title || j.role || "Job Details")} — {j.client || "—"}</h3>
        <div className="spacer" />
        <button className="btn btn-sm btn-ghost" onClick={onClose}>✕</button>
      </div>
      <div className="modal-body">
        <div className="chip-row" style={{ marginBottom: 16 }}>
          <Badge text={jobStatusLabel(statusKey)} color={jobStatusColor(statusKey)} />
          <Badge text={employmentTypeLabel(empKey) || "—"} color="gray" />
          <Badge text={workModeLabel(modeKey) || "—"} color="gray" />
          {fresher && <Badge text="Fresher" color="violet" />}
          {contractMonths && <Badge text={`${contractMonths} mo`} color="blue" />}
        </div>
        <dl className="kv">
          <dt>Location</dt><dd>{j.location || "—"}</dd>
          <dt>Experience</dt>
          <dd>{minExp ?? "?"}–{maxExp ?? "?"} yrs{fresher ? " · fresher" : ""}</dd>
          <dt>Budget</dt>
          <dd>
            {j.minSalary ?? j.budget_min ?? "?"} – {j.maxSalary ?? j.budget_max ?? "?"} {j.currency || ""} <span className="hint">{j.engagement?.budgetUnit?.label || payPeriod(empKey)}</span>
          </dd>
          <dt>Notice period</dt><dd>{j.noticePeriod || j.notice_period || "—"}</dd>
          <dt>Shift</dt><dd>{j.shiftTimings || j.shift_timings || "—"}</dd>
          <dt>Positions</dt><dd>{j.numberOfPositions ?? j.no_of_positions ?? "—"}</dd>
          <dt>Recruiters</dt>
          <dd>
            {j.recruiter ||
              (Array.isArray(j.recruiters) && j.recruiters.length > 0
                ? j.recruiters
                    .map((r) => {
                      const id = r.recruiterUserId ?? r.id ?? r;
                      return userMap[id] || (typeof r === "string" ? r : (id ? `User #${id}` : ""));
                    })
                    .filter(Boolean)
                    .join(", ") || "—"
                : "—")}
          </dd>
          <dt>Hiring manager</dt>
          <dd>{j.hiring_manager || (j.hiringManagerUserId ? (userMap[j.hiringManagerUserId] || `User #${j.hiringManagerUserId}`) : "—")}</dd>
          <dt>Skills</dt>
          <dd>{(Array.isArray(j.requiredSkills) && j.requiredSkills.length > 0 ? j.requiredSkills.join(", ") : j.skills) || "—"}</dd>
          <dt>Preferred skills</dt>
          <dd>{Array.isArray(j.preferredSkills) && j.preferredSkills.length > 0 ? j.preferredSkills.join(", ") : "—"}</dd>
        </dl>
        {j.engagement && (
          <>
            <h4 style={{ margin: "18px 0 6px" }}>Freelance engagement</h4>
            <EngagementDetails engagement={j.engagement} />
          </>
        )}
        <h4 style={{ margin: "18px 0 6px" }}>Job description</h4>
        <div className="muted" style={{ whiteSpace: "pre-wrap", marginBottom: "20px" }}>{j.description || j.detailed_jd || "—"}</div>

        <h4 style={{ margin: "18px 0 10px" }}>Job Distribution Channels</h4>
        {loading ? (
          <p className="muted text-xs">Loading channels...</p>
        ) : (
          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: "16px" }}>
            {/* Han Careers Portal Card */}
            {(() => {
              const d = distributions.find((item) => item.channel === "HAN_CAREERS");
              const active = d && d.status === "PUBLISHED";
              return (
                <div className="card card-pad" style={{ background: "var(--surface-2)", border: "1px solid var(--border)", borderRadius: "8px" }}>
                  <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: "8px" }}>
                    <span style={{ display: "flex", alignItems: "center", gap: "6px", fontSize: "13px", fontWeight: "bold" }}>
                      <Globe className="w-4 h-4 text-indigo-500" />
                      Han Careers Portal
                    </span>
                    <Badge text={active ? "Published" : "Not Distributed"} color={active ? "green" : "gray"} />
                  </div>
                  <p className="muted" style={{ fontSize: "11px", marginBottom: "10px" }}>
                    Show on the public careers job board.
                  </p>
                  {active && d.external_url && (
                    <div style={{ marginBottom: "10px", fontSize: "11px" }}>
                      <a href={d.external_url} target="_blank" rel="noreferrer" style={{ color: "var(--primary)", fontWeight: "bold" }}>
                        View Posting ↗
                      </a>
                    </div>
                  )}
                  <div>
                    {active ? (
                      <button className="btn btn-sm btn-ghost" onClick={() => handleWithdraw("HAN_CAREERS")} style={{ color: "var(--danger)" }}>
                        Withdraw
                      </button>
                    ) : (
                      <button className="btn btn-sm btn-primary" onClick={() => handlePublish("HAN_CAREERS")}>
                        Publish
                      </button>
                    )}
                  </div>
                </div>
              );
            })()}

            {/* LinkedIn Jobs Card */}
            {(() => {
              const d = distributions.find((item) => item.channel === "LINKEDIN");
              const isEnabled = settings ? settings.linkedin_enabled : false;

              let statusText = "Not Distributed";
              let badgeColor = "gray";
              let showUrl = false;
              let showError = false;
              let buttons = null;

              if (!isEnabled) {
                statusText = "Not Connected";
                badgeColor = "gray";
                buttons = <p className="muted text-xs">LinkedIn not configured in Settings.</p>;
              } else if (!d || d.status === "CLOSED") {
                statusText = "Connected";
                badgeColor = "blue";
                buttons = (
                  <button className="btn btn-sm btn-primary" onClick={() => handlePublish("LINKEDIN")}>
                    Publish
                  </button>
                );
              } else if (d.status === "PENDING") {
                statusText = "Publishing";
                badgeColor = "amber";
                buttons = (
                  <div style={{ display: "flex", gap: "8px", alignItems: "center" }}>
                    <span className="text-xs text-text-muted">In Progress...</span>
                    <button className="btn btn-sm btn-ghost" onClick={() => loadDistributions()}>
                      Refresh
                    </button>
                  </div>
                );
              } else if (d.status === "PUBLISHED") {
                statusText = "Published";
                badgeColor = "green";
                showUrl = true;
                buttons = (
                  <div style={{ display: "flex", gap: "8px" }}>
                    <button className="btn btn-sm btn-primary" onClick={() => handlePublish("LINKEDIN")}>
                      Update
                    </button>
                    <button className="btn btn-sm btn-ghost" onClick={() => handleWithdraw("LINKEDIN")} style={{ color: "var(--danger)" }}>
                      Withdraw
                    </button>
                  </div>
                );
              } else if (d.status === "FAILED") {
                statusText = "Failed";
                badgeColor = "red";
                showError = true;
                buttons = (
                  <button className="btn btn-sm btn-primary" onClick={() => handlePublish("LINKEDIN")}>
                    Retry
                  </button>
                );
              }

              return (
                <div className="card card-pad" style={{ background: "var(--surface-2)", border: "1px solid var(--border)", borderRadius: "8px" }}>
                  <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", marginBottom: "8px" }}>
                    <span style={{ display: "flex", alignItems: "center", gap: "6px", fontSize: "13px", fontWeight: "bold" }}>
                      <svg className="w-4 h-4 text-blue-600 fill-current" viewBox="0 0 24 24" style={{ display: "inline-block" }}>
                        <path d="M19 0h-14c-2.761 0-5 2.239-5 5v14c0 2.761 2.239 5 5 5h14c2.762 0 5-2.239 5-5v-14c0-2.761-2.238-5-5-5zm-11 19h-3v-11h3v11zm-1.5-12.268c-.966 0-1.75-.79-1.75-1.764s.784-1.764 1.75-1.764 1.75.79 1.75 1.764-.783 1.764-1.75 1.764zm13.5 12.268h-3v-5.604c0-3.368-4-3.113-4 0v5.604h-3v-11h3v1.765c1.396-2.586 7-2.777 7 2.476v6.759z"/>
                      </svg>
                      LinkedIn Jobs
                    </span>
                    <Badge text={statusText} color={badgeColor} />
                  </div>
                  
                  {showError && d && d.error_message && (
                    <p style={{ fontSize: "11px", color: "var(--danger)", margin: "4px 0 10px", wordBreak: "break-word" }}>
                      ⚠️ {d.error_message}
                    </p>
                  )}

                  {showUrl && d && d.external_url && (
                    <div style={{ marginBottom: "10px", fontSize: "11px" }}>
                      <a href={d.external_url} target="_blank" rel="noreferrer" style={{ color: "var(--primary)", fontWeight: "bold" }}>
                        View Posting ↗
                      </a>
                    </div>
                  )}

                  <div style={{ marginTop: "8px" }}>
                    {buttons}
                  </div>
                </div>
              );
            })()}
          </div>
        )}
      </div>
      <div className="modal-foot"><button className="btn" onClick={onClose}>Close</button></div>
    </div>
  );
}
