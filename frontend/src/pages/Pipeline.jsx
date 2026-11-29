import React, { useState, useEffect, useMemo } from "react";
import { useNavigate } from "react-router-dom";
import {
  Layers,
  Search,
  Plus,
  ArrowRight,
  User,
  Briefcase
} from "lucide-react";
import { api, unwrap } from "../lib/api.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { Button } from "../components/ui/Button.jsx";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";
import { fmtDate } from "../lib/format.js";
import CandidateDetailModal from "../modals/CandidateDetailModal.jsx";
import StatusModal from "../modals/StatusModal.jsx";

const STAGE_CONFIGS = [
  {
    key: "applied",
    label: "Applied",
    badgeColor: "bg-blue-500/10 text-blue-600 dark:text-blue-400 border-blue-500/20",
    dotColor: "bg-blue-500",
    headerBg: "bg-blue-50/50 dark:bg-blue-950/20",
    isMatch: (s) => !s || s === "APPLIED" || s === "NEW" || s === "PORTAL" || s.startsWith("JD_")
  },
  {
    key: "screening",
    label: "Screening",
    badgeColor: "bg-violet-500/10 text-violet-600 dark:text-violet-400 border-violet-500/20",
    dotColor: "bg-violet-500",
    headerBg: "bg-violet-50/50 dark:bg-violet-950/20",
    isMatch: (s) => s.includes("SCREEN") || s.includes("SHORTLIST") || s.includes("HM_") || s.includes("HIRING_MANAGER") || s === "INTERVIEW_READY"
  },
  {
    key: "interview",
    label: "Interview",
    badgeColor: "bg-amber-500/10 text-amber-600 dark:text-amber-400 border-amber-500/20",
    dotColor: "bg-amber-500",
    headerBg: "bg-amber-50/50 dark:bg-amber-950/20",
    isMatch: (s) => s.includes("L1") || s.includes("L2") || s.includes("INTERVIEW") || s.includes("ROUND") || s.includes("RESCHEDULE")
  },
  {
    key: "offered",
    label: "Offered / Rate Card",
    badgeColor: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
    dotColor: "bg-emerald-500",
    headerBg: "bg-emerald-50/50 dark:bg-emerald-950/20",
    isMatch: (s) => s.includes("OFFER") || s === "SELECTED" || s === "HIRED" || s.includes("NEGOTIATION") || s.includes("RATE_CARD") || s.includes("ON_BOARDED") || s.includes("FREELANCER")
  }
];

export default function Pipeline() {
  const auth = useAuth();
  const navigate = useNavigate();
  const { openModal } = useModal();
  const toast = useToast();

  const [jobs, setJobs] = useState([]);
  const [selectedJobId, setSelectedJobId] = useState("");
  const [candidatesMap, setCandidatesMap] = useState({});
  const [applications, setApplications] = useState([]);
  const [loading, setLoading] = useState(true);
  const [loadingApps, setLoadingApps] = useState(false);
  const [searchQuery, setSearchQuery] = useState("");

  // Load available jobs and candidates
  useEffect(() => {
    let mounted = true;
    setLoading(true);

    const jobQuery =
      auth.role === "RECRUITER" && auth.user?.id != null
        ? `/jobs?recruiterUserId=${auth.user.id}&size=100`
        : auth.role === "HIRING_MANAGER" && auth.user?.id != null
        ? `/jobs?hiringManagerUserId=${auth.user.id}&size=100`
        : "/jobs?size=100";

    Promise.all([
      api.get(jobQuery).then(unwrap).catch(() => ({ items: [] })),
      api.get("/candidates/search?size=100").then(unwrap).catch(() => ({ items: [] }))
    ])
      .then(([jobsRes, candsRes]) => {
        if (!mounted) return;
        const jList = jobsRes?.items || (Array.isArray(jobsRes) ? jobsRes : []);
        setJobs(jList);
        if (jList.length > 0 && !selectedJobId) {
          setSelectedJobId(String(jList[0].id));
        }

        const cList = candsRes?.items || (Array.isArray(candsRes) ? candsRes : []);
        const map = {};
        cList.forEach((c) => {
          if (c?.id) map[c.id] = c;
        });
        setCandidatesMap(map);
      })
      .finally(() => {
        if (!mounted) return;
        setLoading(false);
      });

    return () => {
      mounted = false;
    };
  }, [auth.role, auth.user?.id]);

  // When selectedJobId changes, load real applications
  const loadApplications = (jobId) => {
    if (!jobId) return;
    setLoadingApps(true);
    api.get(`/applications/by-job/${encodeURIComponent(jobId)}`)
      .then(async (res) => {
        const list = unwrap(res) || [];
        const appList = Array.isArray(list) ? list : [];
        setApplications(appList);

        const neededCandIds = [...new Set(appList.map((a) => a.candidateId).filter((id) => id != null && !candidatesMap[id]))];
        if (neededCandIds.length > 0) {
          try {
            const candRes = await api.get(`/candidates/search?ids=${neededCandIds.join(",")}&size=100`).then(unwrap);
            const items = candRes?.items || (Array.isArray(candRes) ? candRes : []);
            if (items.length > 0) {
              setCandidatesMap((prev) => {
                const next = { ...prev };
                items.forEach((c) => {
                  if (c?.id) next[c.id] = c;
                });
                return next;
              });
            }
          } catch {
            // Ignore if candidate search fails
          }
        }
      })
      .catch(() => {
        setApplications([]);
      })
      .finally(() => {
        setLoadingApps(false);
      });
  };

  useEffect(() => {
    if (selectedJobId) {
      loadApplications(selectedJobId);
    }
  }, [selectedJobId]);

  const activeJob = useMemo(() => {
    return jobs.find((j) => String(j.id) === String(selectedJobId)) || jobs[0] || null;
  }, [jobs, selectedJobId]);

  const initials = (name) => {
    if (!name) return "C";
    return name
      .trim()
      .split(/\s+/)
      .map((p) => p[0])
      .slice(0, 2)
      .join("")
      .toUpperCase();
  };

  // Group real applications into the 4 stage columns
  const columns = useMemo(() => {
    return STAGE_CONFIGS.map((col) => {
      const matched = applications.filter((app) => {
        const s = String(app.status || "").toUpperCase();
        return col.isMatch(s);
      });

      const filtered = matched
        .filter((app) => {
          if (!searchQuery.trim()) return true;
          const q = searchQuery.toLowerCase();
          const cand = candidatesMap[app.candidateId] || {};
          const name = (cand.name || app.candidateName || "").toLowerCase();
          const skills = (cand.primarySkill || cand.skills || "").toLowerCase();
          return name.includes(q) || skills.includes(q);
        })
        .sort((a, b) => {
          const timeA = new Date(a.updatedAt || a.createdAt || 0).getTime();
          const timeB = new Date(b.updatedAt || b.createdAt || 0).getTime();
          return timeB - timeA;
        });

      return {
        ...col,
        items: filtered,
        totalInStage: matched.length
      };
    });
  }, [applications, candidatesMap, searchQuery]);

  return (
    <div className="space-y-5">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-xl font-bold text-text">Application Pipeline</h1>
            {activeJob && (
              <span className="text-xs font-semibold px-2.5 py-0.5 rounded-full bg-surface-2 border border-border text-text-muted">
                REQ-{String(activeJob.id).slice(0, 8)} · {activeJob.title || activeJob.role}
              </span>
            )}
          </div>
          <p className="text-xs text-text-muted mt-0.5">
            Real-time candidate progression board across active hiring stages.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {jobs.length > 0 && (
            <select
              value={selectedJobId}
              onChange={(e) => setSelectedJobId(e.target.value)}
              className="text-xs font-semibold px-3 py-2 rounded-xl bg-surface border border-border text-text shadow-2xs hover:border-primary/50 focus:outline-none focus:ring-1.5 focus:ring-primary"
            >
              {jobs.map((j) => (
                <option key={j.id} value={j.id}>
                  #{String(j.id).slice(0, 8)} — {j.title || j.role || "Untitled"}
                </option>
              ))}
            </select>
          )}

          <Button
            variant="primary"
            icon={Plus}
            onClick={() => navigate("/candidates/new")}
          >
            Add Candidate
          </Button>
        </div>
      </div>

      {/* Toolbar */}
      <div className="flex flex-wrap items-center justify-between gap-3 p-3 rounded-2xl bg-surface border border-border shadow-xs">
        <div className="relative flex-1 min-w-[240px] max-w-md">
          <Search className="w-4 h-4 absolute left-3 top-2.5 text-text-faint pointer-events-none" />
          <input
            type="text"
            placeholder="Search candidate name, role, skills..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            className="w-full pl-9 pr-3 py-1.5 rounded-xl text-xs bg-surface-2 border border-border text-text placeholder:text-text-faint focus:outline-none focus:ring-1.5 focus:ring-primary"
          />
        </div>

        <div className="flex items-center gap-2 text-xs text-text-muted">
          <span className="font-semibold text-text">
            {activeJob?.numberOfPositions ?? "—"} Open Position(s)
          </span>
          <span>·</span>
          <span>{activeJob?.client || "Enterprise ATS"}</span>
          <span>·</span>
          <span className="font-bold text-primary">{applications.length} Total Applications</span>
        </div>
      </div>

      {/* Kanban Board Grid */}
      {loading || loadingApps ? (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
          {STAGE_CONFIGS.map((col) => (
            <div key={col.key} className="rounded-2xl border border-border bg-surface p-4 space-y-3">
              <CardSkeleton />
              <CardSkeleton />
            </div>
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
          {columns.map((col) => (
            <div
              key={col.key}
              className="rounded-2xl border border-border bg-surface shadow-xs flex flex-col overflow-hidden transition-all duration-200 hover:border-border-strong"
            >
              {/* Column Header */}
              <div
                className={`p-3.5 border-b border-border flex items-center justify-between ${col.headerBg}`}
              >
                <div className="flex items-center gap-2">
                  <span className={`w-2.5 h-2.5 rounded-full ${col.dotColor}`} />
                  <span className="font-black text-xs text-text uppercase tracking-wider">
                    {col.label}
                  </span>
                </div>
                <span
                  className={`px-2 py-0.5 rounded-full text-[11px] font-bold border ${col.badgeColor}`}
                >
                  {col.totalInStage}
                </span>
              </div>

              {/* Column Cards */}
              <div className="p-3 space-y-2.5 flex-1 min-h-[360px] bg-surface-2/30">
                {col.items.length === 0 ? (
                  <div className="py-12 text-center text-text-faint text-xs">
                    No candidates in this stage
                  </div>
                ) : (
                  col.items.map((app) => {
                    const cand = candidatesMap[app.candidateId] || {};
                    const cName = cand.name || app.candidateName || `Candidate #${app.candidateId || "—"}`;
                    const exp = cand.experience ? `${cand.experience} Yrs` : "—";
                    const skills = cand.primarySkill || cand.skills || cand.currentCompany || "—";

                    return (
                      <div
                        key={app.id}
                        onClick={() =>
                          openModal((close) => (
                            <CandidateDetailModal
                              id={app.candidateId}
                              applicationId={app.id}
                              onClose={close}
                            />
                          ))
                        }
                        className="p-3.5 rounded-xl border border-border bg-surface hover:border-primary/50 hover:shadow-md transition-all duration-150 cursor-pointer group space-y-2"
                      >
                        <div className="flex items-center justify-between">
                          <div className="flex items-center gap-2.5">
                            <div className="w-8 h-8 rounded-full bg-gradient-to-tr from-primary/20 to-violet/20 border border-primary/30 text-primary font-bold text-xs flex items-center justify-center shrink-0">
                              {initials(cName)}
                            </div>
                            <div>
                              <div className="font-bold text-xs text-text group-hover:text-primary transition-colors">
                                {cName}
                              </div>
                              <div className="text-[10.5px] text-text-faint">
                                {exp} · {skills}
                              </div>
                            </div>
                          </div>
                        </div>

                        <div className="flex items-center justify-between pt-1 border-t border-border/50 text-[10.5px]">
                          <span className="font-semibold text-text-muted">
                            Status: <span className="text-text font-bold">{app.statusLabel || app.status}</span>
                          </span>
                          {(app.updatedAt || app.createdAt) && (
                            <span className="font-mono text-[10px] text-text-faint">
                              {fmtDate(app.updatedAt || app.createdAt)}
                            </span>
                          )}
                          <button
                            type="button"
                            onClick={(e) => {
                              e.stopPropagation();
                              openModal((close) => (
                                <StatusModal
                                  candidate={{
                                    name: cName,
                                    id: app.candidateId,
                                    candidateId: app.candidateId,
                                    candidate_id: app.candidateId,
                                    applicationId: app.id,
                                    application_id: app.id,
                                    jobId: app.jobId,
                                    job_id: app.jobId,
                                    status: app.statusLabel || app.status
                                  }}
                                  onClose={() => {
                                    close();
                                    loadApplications(selectedJobId);
                                  }}
                                />
                              ));
                            }}
                            className="text-primary hover:text-violet font-bold flex items-center gap-0.5"
                          >
                            <span>Move</span>
                            <ArrowRight className="w-3 h-3" />
                          </button>
                        </div>
                      </div>
                    );
                  })
                )}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
