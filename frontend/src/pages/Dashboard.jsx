import React, { useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  Briefcase,
  Users,
  GitPullRequest,
  Award,
  Calendar,
  AlertTriangle,
  ChevronRight,
  Download,
  Plus,
  ArrowUpRight,
  TrendingUp,
  Clock,
  UserCheck,
  CheckCircle2,
  AlertCircle,
  FileText,
  ShieldCheck,
  Layers,
  Sparkles,
  UserPlus,
  ExternalLink,
  MessageSquare,
  ClipboardList,
  Video,
  Check
} from "lucide-react";
import {
  loadDashboardOverview,
  DEFAULT_STALLED_REVIEW_HOURS,
  DEFAULT_DORMANT_REQ_DAYS,
} from "../lib/dashboardOverview.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useAsync } from "../hooks/useAsync.js";
import { Badge, ErrorBox } from "../components/ui/primitives.jsx";
import { MetricSkeleton, CardSkeleton } from "../components/ui/Skeletons.jsx";
import { fmtDate } from "../lib/format.js";
import { getQueueRoute, PERM } from "../lib/constants.js";

// Single source of truth: operational SLA defaults re-exported from dashboardOverview.js
export { DEFAULT_STALLED_REVIEW_HOURS, DEFAULT_DORMANT_REQ_DAYS };

// Overview sources whose failure means "we could not load this", as opposed to
// sections that are pending service integration.
const DATA_SOURCES = new Set(["jobs", "candidates", "applications", "interviews", "work_queue", "activity"]);
const DATA_UNAVAILABLE = "Data unavailable";
const SYNC_PENDING = "Sync pending";

function Unavailable({ text, className = "" }) {
  return <div className={`text-center py-8 text-text-faint text-xs font-medium ${className}`}>{text}</div>;
}

export default function Dashboard() {
  const auth = useAuth();
  const navigate = useNavigate();
  const [dateRange, setDateRange] = useState("30");
  const [queueTab, setQueueTab] = useState("blocking"); // "blocking" | "all"

  // Composed from Job, Candidate, Application and Interview Services
  const { data, loading, error, refresh } = useAsync(
    () => loadDashboardOverview(Number(dateRange)),
    [dateRange]
  );

  // Role detection and preview switcher for Admins
  const rawRole = String(auth?.role || auth?.user?.user_type || auth?.user?.userType || "").toUpperCase();
  const isActualAdmin = Boolean(auth?.isManagement || ["SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER", "ADMIN"].includes(rawRole));
  
  const [previewRole, setPreviewRole] = useState(null);
  const activeRole = previewRole || rawRole || "RECRUITER";

  const isAdminView = isActualAdmin && (!previewRole || ["SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER", "ADMIN"].includes(activeRole));
  const isRecruiterView = activeRole === "RECRUITER";
  const isHiringManagerView = activeRole === "HIRING_MANAGER";
  const isInterviewerView = ["INTERVIEW_PANELIST", "INTERVIEWER"].includes(activeRole) || (!isAdminView && !isRecruiterView && !isHiringManagerView && auth?.has?.(PERM.IV_FB) && !auth?.has?.(PERM.JOB));

  const getGreeting = () => {
    const hr = new Date().getHours();
    if (hr < 12) return "Good morning";
    if (hr < 17) return "Good afternoon";
    return "Good evening";
  };

  const getFormattedDate = () => {
    return new Date().toLocaleDateString("en-US", {
      weekday: "long",
      year: "numeric",
      month: "long",
      day: "numeric"
    });
  };

  const getRoleBadge = (roleKey) => {
    switch (roleKey) {
      case "SYSTEM_ADMIN":
      case "MANAGEMENT":
      case "HR_MANAGER":
      case "ADMIN":
        return { label: "Executive Admin", class: "dashboard-role-pill-admin" };
      case "RECRUITER":
        return { label: "Recruiter Workspace", class: "dashboard-role-pill-recruiter" };
      case "HIRING_MANAGER":
        return { label: "Hiring Manager", class: "dashboard-role-pill-hiring_manager" };
      case "INTERVIEW_PANELIST":
      case "INTERVIEWER":
        return { label: "Interview Panelist", class: "dashboard-role-pill-interviewer" };
      default:
        return { label: auth?.roleLabel || "Recruitment Workspace", class: "dashboard-role-pill-recruiter" };
    }
  };

  if (loading) {
    return (
      <div className="p-6 space-y-6">
        <div className="h-16 bg-surface-2 rounded-xl animate-pulse w-1/3" />
        <MetricSkeleton />
        <CardSkeleton />
      </div>
    );
  }

  if (error) {
    return (
      <div className="p-6">
        <ErrorBox err={error} />
      </div>
    );
  }

  const {
    metrics = {},
    work_queue = [],
    risks = [],
    pipeline = { stages: {}, rejections: {} },
    interviews = [],
    activity = [],
    trends = { labels: [], candidates: [], hires: [] },
    recent_jobs = [],
    unavailable = []
  } = data || {};

  const failed = new Set(
    unavailable.filter((u) => DATA_SOURCES.has(u.section)).map((u) => u.section)
  );
  const pendingSync = new Set(
    unavailable.filter((u) => !DATA_SOURCES.has(u.section)).map((u) => u.section)
  );
  const missingNote = (source) => (failed.has(source) ? DATA_UNAVAILABLE : SYNC_PENDING);
  const shown = (value) => (value === null || value === undefined ? "—" : value);
  const applicationsFailed = failed.has("applications");
  const uncheckedRisks = ["risks.pending_offers", "risks.overdue_feedback"].some((s) => pendingSync.has(s));
  const riskDataFailed = failed.has("jobs") || applicationsFailed;

  // Filter queues to display in the Operational Task Hub
  const blockingQueues = work_queue.filter((q) => q.blocking);
  const displayedQueues = queueTab === "blocking" ? (blockingQueues.length > 0 ? blockingQueues : work_queue.slice(0, 4)) : work_queue;

  const roleMeta = getRoleBadge(activeRole);

  // Derive active jobs list for Open Requirements (8) table
  const openReqJobs = Array.isArray(recent_jobs) ? recent_jobs.slice(0, 8) : [];

  // Derive employment distribution for Hiring at a Glance Donut
  const employmentCounts = {
    "Full-time": 0,
    "Contract": 0,
    "Internship": 0,
    "Freelancer": 0,
  };
  if (Array.isArray(recent_jobs) && recent_jobs.length > 0) {
    recent_jobs.forEach((j) => {
      const t = String(j.employmentType || "").toUpperCase();
      if (t.includes("FULL")) employmentCounts["Full-time"] += 1;
      else if (t.includes("CONTRACT")) employmentCounts["Contract"] += 1;
      else if (t.includes("INTERN")) employmentCounts["Internship"] += 1;
      else if (t.includes("FREE") || t.includes("TEMP")) employmentCounts["Freelancer"] += 1;
      else employmentCounts["Full-time"] += 1;
    });
  }
  const totalEmp = Math.max(1, Object.values(employmentCounts).reduce((a, b) => a + b, 0));

  // Donut arcs are derived only from the real employmentCounts above — never fixed
  // percentages. A failed jobs load is "unavailable" (not a factual zero), and a
  // zero total renders no segments (avoids zero-length round-cap dots / NaN arcs).
  const employmentUnavailable = failed.has("jobs");
  const employmentTotal = Object.values(employmentCounts).reduce((a, b) => a + b, 0);
  const DONUT_COLORS = { "Full-time": "#8B5CF6", "Contract": "#38BDF8", "Internship": "#F59E0B", "Freelancer": "#10B981" };
  let donutOffset = 0;
  const donutSegments =
    employmentUnavailable || employmentTotal === 0
      ? []
      : Object.entries(employmentCounts)
          .filter(([, count]) => count > 0)
          .map(([label, count]) => {
            const pct = (count / employmentTotal) * 100;
            const segment = { label, pct, offset: donutOffset, color: DONUT_COLORS[label] };
            donutOffset += pct;
            return segment;
          });
  const empLegendValue = (label) =>
    employmentUnavailable
      ? "—"
      : `${employmentCounts[label]} (${Math.round((employmentCounts[label] / totalEmp) * 100)}%)`;

  // Derive funnel stages
  const totalFunnelApplied = metrics.candidates || 0;
  const stageScreened = (pipeline.stages?.["Screening"] || 0) + (pipeline.stages?.["Hiring Manager Review"] || 0);
  const stageInterviewed = (pipeline.stages?.["L1 Interview"] || 0) + (pipeline.stages?.["L2 Interview"] || 0) + (pipeline.stages?.["HR / Managerial"] || 0) + (pipeline.stages?.["L1-Selected"] || 0) + (pipeline.stages?.["L2-Selected"] || 0);
  const stageOffered = (pipeline.stages?.["Selected"] || 0) + (pipeline.stages?.["Offer"] || 0) + (pipeline.stages?.["HR-Round"] || 0);
  const stageHired = metrics.offers_accepted || pipeline.stages?.["Joined"] || pipeline.stages?.["Offer-Accepted"] || pipeline.stages?.["Onboarded"] || 0;

  return (
    <div className="space-y-6" data-testid="dashboard-container">
      {/* 1. Header Area with Role-Aware Context */}
      <div className="flex flex-wrap items-center justify-between gap-4 bg-surface p-6 rounded-2xl border border-border shadow-xs">
        <div className="space-y-1.5">
          <div className="flex items-center gap-2.5">
            <span className={`dashboard-role-pill ${roleMeta.class}`} data-testid="role-indicator-badge">
              {roleMeta.label}
            </span>
            <span className="text-xs font-bold text-text-muted uppercase tracking-wider">Enterprise ATS</span>
          </div>
          <h1 className="text-2xl font-black text-text tracking-tight">
            {getGreeting()}, {auth.user?.name ? auth.user.name.split(" ")[0] : "User"} 👋
          </h1>
          <p className="text-xs text-text-faint font-medium flex items-center gap-1.5">
            <Calendar className="w-3.5 h-3.5 text-primary" />
            <span>Here's your hiring overview for today — {getFormattedDate()}</span>
          </p>
        </div>

        {/* Header Actions & Controls */}
        <div className="flex flex-wrap items-center gap-2">
          {/* Admin Role Preview Switcher */}
          {isActualAdmin && (
            <div className="hidden sm:flex items-center bg-surface-2 p-1 rounded-xl border border-border text-xs mr-1" data-testid="role-view-switcher">
              <button
                type="button"
                onClick={() => setPreviewRole(null)}
                className={`px-2.5 py-1 rounded-lg font-semibold transition-all cursor-pointer ${
                  isAdminView ? "bg-surface text-text shadow-xs font-bold" : "text-text-muted hover:text-text"
                }`}
              >
                Admin
              </button>
              <button
                type="button"
                onClick={() => setPreviewRole("RECRUITER")}
                className={`px-2.5 py-1 rounded-lg font-semibold transition-all cursor-pointer ${
                  previewRole === "RECRUITER" ? "bg-surface text-text shadow-xs font-bold" : "text-text-muted hover:text-text"
                }`}
              >
                Recruiter
              </button>
              <button
                type="button"
                onClick={() => setPreviewRole("HIRING_MANAGER")}
                className={`px-2.5 py-1 rounded-lg font-semibold transition-all cursor-pointer ${
                  previewRole === "HIRING_MANAGER" ? "bg-surface text-text shadow-xs font-bold" : "text-text-muted hover:text-text"
                }`}
              >
                Hiring Manager
              </button>
              <button
                type="button"
                onClick={() => setPreviewRole("INTERVIEW_PANELIST")}
                className={`px-2.5 py-1 rounded-lg font-semibold transition-all cursor-pointer ${
                  previewRole === "INTERVIEW_PANELIST" ? "bg-surface text-text shadow-xs font-bold" : "text-text-muted hover:text-text"
                }`}
              >
                Interviewer
              </button>
            </div>
          )}

          <select
            value={dateRange}
            onChange={(e) => setDateRange(e.target.value)}
            className="text-xs font-semibold bg-surface border border-border rounded-lg px-3 py-2 text-text-muted focus:ring-2 focus:ring-primary/20 cursor-pointer"
            aria-label="Filter date range"
          >
            <option value="7">Last 7 days</option>
            <option value="30">Last 30 days</option>
            <option value="90">Last 90 days</option>
          </select>

          <button
            onClick={() => window.print()}
            className="btn btn-sm btn-ghost hover:bg-surface-2 text-text-muted flex items-center gap-1.5 text-xs"
            title="Export or print dashboard overview"
          >
            <Download className="w-3.5 h-3.5" />
            <span>Export</span>
          </button>

          {/* Contextual Action Button based on Role / Permission */}
          {isAdminView && auth.isManagement && (
            <button
              onClick={() => navigate("/requirements/new")}
              className="btn btn-sm btn-primary flex items-center gap-1.5 text-xs font-semibold"
            >
              <Plus className="w-3.5 h-3.5" />
              <span>Post Requirement</span>
            </button>
          )}

          {isRecruiterView && (
            <button
              onClick={() => navigate("/candidates/new")}
              className="btn btn-sm btn-primary flex items-center gap-1.5 text-xs font-semibold"
            >
              <UserPlus className="w-3.5 h-3.5" />
              <span>Add Candidate</span>
            </button>
          )}

          {isHiringManagerView && (
            <button
              onClick={() => navigate("/candidates")}
              className="btn btn-sm btn-primary flex items-center gap-1.5 text-xs font-semibold"
            >
              <CheckCircle2 className="w-3.5 h-3.5" />
              <span>Review Candidates</span>
            </button>
          )}

          {isInterviewerView && (
            <button
              onClick={() => navigate("/my-interviews")}
              className="btn btn-sm btn-primary flex items-center gap-1.5 text-xs font-semibold"
            >
              <Clock className="w-3.5 h-3.5" />
              <span>My Interviews</span>
            </button>
          )}
        </div>
      </div>

      {/* 2. Executive Metrics Strip (Role-Tailored KPI Grid) */}
      <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-7 gap-4" data-testid="executive-metrics-strip">
        {isAdminView && (
          <>
            <KPICard
              icon={Briefcase}
              label="Active Req."
              value={shown(metrics.active_requirements)}
              sub={
                metrics.active_requirements_trend === null
                  ? missingNote("jobs")
                  : `+${metrics.active_requirements_trend} in last ${dateRange}d`
              }
              color="indigo"
              onClick={() => navigate("/requirements")}
            />
            <KPICard
              icon={Users}
              label="Candidates"
              value={shown(metrics.candidates)}
              sub={
                metrics.candidates === null
                  ? missingNote("candidates")
                  : metrics.candidates_trend === null
                  ? `Trend: ${SYNC_PENDING.toLowerCase()}`
                  : `+${metrics.candidates_trend}% vs last period`
              }
              color="violet"
              onClick={() => navigate("/candidates")}
            />
            <KPICard
              icon={GitPullRequest}
              label="In Pipeline"
              value={shown(metrics.pipeline)}
              sub={metrics.pipeline === null ? missingNote("applications") : "Active applications"}
              color="blue"
              onClick={() => navigate("/candidates")}
            />
            <KPICard
              icon={UserCheck}
              label="Open Positions"
              value={shown(metrics.open_positions)}
              sub={metrics.open_positions === null ? missingNote("jobs") : "Across active requisitions"}
              color="indigo"
              onClick={() => navigate("/requirements")}
            />
            <KPICard
              icon={Calendar}
              label="Interviews"
              value={shown(metrics.interviews)}
              sub={metrics.interviews === null ? missingNote("interviews") : "Upcoming rounds (7d)"}
              color="amber"
              onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
            />
            <KPICard
              icon={Award}
              label="Offers"
              value={shown(metrics.offers)}
              sub={metrics.offers_accepted === null ? missingNote("applications") : `${metrics.offers_accepted} accepted`}
              color="emerald"
              onClick={() => navigate("/reports")}
            />
            <KPICard
              icon={TrendingUp}
              label="Hiring Rate"
              value={metrics.hiring_rate === null ? "—" : `${metrics.hiring_rate}%`}
              sub={metrics.hiring_rate === null ? DATA_UNAVAILABLE : "Positive conversion"}
              color="cyan"
              onClick={() => navigate("/reports")}
            />
          </>
        )}

        {isRecruiterView && (
          <>
            <KPICard
              icon={Briefcase}
              label="Active Req."
              value={shown(metrics.active_requirements)}
              sub={
                metrics.active_requirements_trend === null
                  ? missingNote("jobs")
                  : `+${metrics.active_requirements_trend} in last ${dateRange}d`
              }
              color="indigo"
              onClick={() => navigate("/requirements")}
            />
            <KPICard
              icon={GitPullRequest}
              label="In Pipeline"
              value={shown(metrics.pipeline)}
              sub={metrics.pipeline === null ? missingNote("applications") : "Active candidates"}
              color="blue"
              onClick={() => navigate("/candidates")}
            />
            <KPICard
              icon={Users}
              label="Candidates"
              value={shown(metrics.candidates)}
              sub={metrics.candidates === null ? missingNote("candidates") : "Total talent pool"}
              color="violet"
              onClick={() => navigate("/candidates")}
            />
            <KPICard
              icon={Calendar}
              label="Interviews"
              value={shown(metrics.interviews)}
              sub={metrics.interviews === null ? missingNote("interviews") : "Next 7 days"}
              color="amber"
              onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
            />
            <KPICard
              icon={Award}
              label="Offers"
              value={shown(metrics.offers)}
              sub={metrics.offers_accepted === null ? missingNote("applications") : `${metrics.offers_accepted} accepted`}
              color="emerald"
              onClick={() => navigate("/reports")}
            />
            <KPICard
              icon={TrendingUp}
              label="Hiring Rate"
              value={metrics.hiring_rate === null ? "—" : `${metrics.hiring_rate}%`}
              sub={metrics.hiring_rate === null ? DATA_UNAVAILABLE : "Conversion velocity"}
              color="cyan"
              onClick={() => navigate("/reports")}
            />
            <KPICard
              icon={UserCheck}
              label="Positions"
              value={shown(metrics.open_positions)}
              sub={metrics.open_positions === null ? missingNote("jobs") : "Open targets"}
              color="indigo"
              onClick={() => navigate("/requirements")}
            />
          </>
        )}

        {isHiringManagerView && (
          <>
            <KPICard
              icon={Briefcase}
              label="Open Req."
              value={shown(metrics.active_requirements)}
              sub={
                metrics.active_requirements_trend === null
                  ? missingNote("jobs")
                  : `+${metrics.active_requirements_trend} in last ${dateRange}d`
              }
              color="indigo"
              onClick={() => navigate("/requirements")}
            />
            <KPICard
              icon={UserCheck}
              label="Positions"
              value={shown(metrics.open_positions)}
              sub={metrics.open_positions === null ? missingNote("jobs") : "To be filled"}
              color="indigo"
              onClick={() => navigate("/requirements")}
            />
            <KPICard
              icon={GitPullRequest}
              label="In Pipeline"
              value={shown(metrics.pipeline)}
              sub={metrics.pipeline === null ? missingNote("applications") : "Candidates in review"}
              color="blue"
              onClick={() => navigate("/candidates")}
            />
            <KPICard
              icon={Calendar}
              label="Interviews"
              value={shown(metrics.interviews)}
              sub={metrics.interviews === null ? missingNote("interviews") : "Technical rounds"}
              color="amber"
              onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
            />
            <KPICard
              icon={Award}
              label="Offers Accepted"
              value={shown(metrics.offers_accepted)}
              sub={metrics.offers === null ? missingNote("applications") : `of ${metrics.offers} extended`}
              color="emerald"
              onClick={() => navigate("/reports")}
            />
            <KPICard
              icon={TrendingUp}
              label="Fill Rate"
              value={metrics.hiring_rate === null ? "—" : `${metrics.hiring_rate}%`}
              sub={metrics.hiring_rate === null ? DATA_UNAVAILABLE : "Positive selection"}
              color="cyan"
              onClick={() => navigate("/reports")}
            />
            <KPICard
              icon={Users}
              label="Total Pool"
              value={shown(metrics.candidates)}
              sub={metrics.candidates === null ? missingNote("candidates") : "Evaluated profiles"}
              color="violet"
              onClick={() => navigate("/candidates")}
            />
          </>
        )}

        {isInterviewerView && (
          <>
            <KPICard
              icon={Calendar}
              label="Interviews"
              value={shown(metrics.interviews)}
              sub={metrics.interviews === null ? missingNote("interviews") : "Upcoming (next 7d)"}
              color="amber"
              onClick={() => navigate("/my-interviews")}
            />
            <KPICard
              icon={Clock}
              label="Rounds Today"
              value={shown(interviews.length)}
              sub="Scheduled sessions"
              color="indigo"
              onClick={() => navigate("/my-interviews")}
            />
            <KPICard
              icon={ClipboardList}
              label="Pending Feedback"
              value={shown(work_queue.find((q) => q.key === "feedback_pending")?.count ?? 0)}
              sub="Scorecards required"
              color="blue"
              onClick={() => navigate("/my-interviews?feedback=pending")}
            />
            <KPICard
              icon={Users}
              label="In Review"
              value={shown(metrics.pipeline)}
              sub={metrics.pipeline === null ? missingNote("applications") : "Active candidates"}
              color="violet"
              onClick={() => navigate("/candidates")}
            />
            <KPICard
              icon={Award}
              label="Offers Finalized"
              value={shown(metrics.offers_accepted)}
              sub="Successful rounds"
              color="emerald"
              onClick={() => navigate("/reports")}
            />
            <KPICard
              icon={TrendingUp}
              label="Pass Rate"
              value={metrics.hiring_rate === null ? "—" : `${metrics.hiring_rate}%`}
              sub="Evaluation rate"
              color="cyan"
              onClick={() => navigate("/reports")}
            />
            <KPICard
              icon={Briefcase}
              label="Open Roles"
              value={shown(metrics.active_requirements)}
              sub="Active job profiles"
              color="indigo"
              onClick={() => navigate("/requirements")}
            />
          </>
        )}
      </div>

      {/* 3. Genuine Recruitment Risk Alerts */}
      <div className="p-5 bg-surface border border-border rounded-2xl space-y-3.5 shadow-xs" data-testid="recruitment-risks-section">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs font-black text-text uppercase tracking-wider">
            <AlertTriangle className="w-4 h-4 text-warning" />
            <span>Attention Required / Recruitment Risks</span>
          </div>
          {risks.length > 0 ? (
            <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-danger-soft text-danger border border-danger/20">
              {risks.length} Action{risks.length > 1 ? "s" : ""} Required
            </span>
          ) : (
            <span className="text-[10px] font-bold px-2 py-0.5 rounded-full bg-success-soft text-success border border-success/20">
              Operational Status: Clear
            </span>
          )}
        </div>

        {/* Genuine Risk Cards */}
        {risks.length > 0 && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
            {risks.map((risk, index) => (
              <div
                key={index}
                onClick={() => navigate(risk.link)}
                className={`dashboard-risk-card ${
                  risk.urgency === "danger" ? "dashboard-risk-danger" : "dashboard-risk-warning"
                }`}
                data-testid={`risk-alert-${risk.type}`}
              >
                <div className="flex items-center gap-2.5">
                  <AlertCircle className="w-4 h-4 shrink-0" />
                  <div>
                    <span className="text-xs font-bold block">{risk.label}</span>
                    <span className="text-[10px] opacity-80 block">
                      {risk.type === "stalled_review"
                        ? `Exceeds SLA threshold (${DEFAULT_STALLED_REVIEW_HOURS}h review requirement)`
                        : `Exceeds inactivity limit (${DEFAULT_DORMANT_REQ_DAYS}d candidate activity threshold)`}
                    </span>
                  </div>
                </div>
                <div className="flex items-center gap-1 text-xs font-bold">
                  <span>Resolve</span>
                  <ArrowUpRight className="w-4 h-4" />
                </div>
              </div>
            ))}
          </div>
        )}

        {/* Clean handling for 0 risks or service failure (never falsify health) */}
        {risks.length === 0 && (
          <p className="text-xs text-text-faint font-medium">
            {riskDataFailed
              ? "Recruitment risk metrics unavailable — requisition or application services could not be reached."
              : "No operational risks detected across active requisitions."}
          </p>
        )}

        {/* Professional sync notification without internal migration jargon */}
        {uncheckedRisks && (
          <p className="text-[11px] text-text-faint font-medium">
            Offer approval velocity and scorecard feedback SLAs: {SYNC_PENDING.toLowerCase()}.
          </p>
        )}
      </div>

      {/* 4. Operational Task Hub ("My Work") */}
      <div className="space-y-3.5" data-testid="operational-task-hub">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-3">
            <h3 className="text-xs font-black tracking-wider text-text-muted uppercase">Operational Task Hub</h3>
            <div className="flex items-center bg-surface-2 p-0.5 rounded-lg border border-border text-[11px]">
              <button
                type="button"
                onClick={() => setQueueTab("blocking")}
                className={`px-2 py-0.5 rounded-md font-semibold transition-all cursor-pointer ${
                  queueTab === "blocking" ? "bg-surface text-text shadow-xs font-bold" : "text-text-faint hover:text-text"
                }`}
              >
                Action Required ({blockingQueues.length})
              </button>
              <button
                type="button"
                onClick={() => setQueueTab("all")}
                className={`px-2 py-0.5 rounded-md font-semibold transition-all cursor-pointer ${
                  queueTab === "all" ? "bg-surface text-text shadow-xs font-bold" : "text-text-faint hover:text-text"
                }`}
              >
                All Queues ({work_queue.length})
              </button>
            </div>
          </div>
          <span
            className="text-[11px] text-primary font-bold hover:underline cursor-pointer flex items-center gap-1"
            onClick={() => navigate("/candidates")}
          >
            <span>View all candidates</span>
            <span>→</span>
          </span>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          {displayedQueues.map((q) => (
            <div
              key={q.key}
              onClick={() => navigate(getQueueRoute(q.key))}
              className={`dashboard-hub-card ${
                q.blocking ? "blocking-card" : "standard-card"
              }`}
              data-testid={`queue-card-${q.key}`}
            >
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-2xl font-black text-text tracking-tight">{q.count}</span>
                  {q.blocking && (
                    <span className="text-[10px] font-bold px-1.5 py-0.5 rounded-md bg-danger-soft text-danger">
                      Blocking
                    </span>
                  )}
                </div>
                <span className="text-xs font-bold text-text-muted block mt-1.5">{q.label}</span>
                <span className="text-[11px] text-text-faint mt-1 block leading-normal line-clamp-2">
                  {q.description}
                </span>
              </div>
              <div className="flex items-center text-xs text-primary font-bold mt-4 gap-0.5 hover:translate-x-0.5 transition-transform">
                <span>Open Queue</span>
                <ChevronRight className="w-3.5 h-3.5" />
              </div>
            </div>
          ))}

          {displayedQueues.length === 0 && (
            <div className="col-span-full p-6 text-center text-text-faint text-sm bg-surface border border-border rounded-2xl">
              {failed.has("work_queue")
                ? `Work queues: ${DATA_UNAVAILABLE.toLowerCase()}.`
                : pendingSync.has("work_queue")
                ? `Work queues: ${SYNC_PENDING.toLowerCase()}.`
                : "All operational queues clear — no pending actions requiring immediate attention."}
            </div>
          )}
        </div>
      </div>

      {/* 5. Recruitment Pipeline Funnel & Hiring Trend & Today's Agenda (Hidden for pure interviewers) */}
      {!isInterviewerView && (
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6" data-testid="pipeline-analytics-section">
          
          {/* Card 1: Hiring Funnel */}
          <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 shadow-xs flex flex-col justify-between">
            <div>
              <div className="flex items-center justify-between">
                <h3 className="text-sm font-bold text-text">Hiring Funnel</h3>
                <span className="text-[11px] text-text-faint">Stage Conversion</span>
              </div>
              <p className="text-xs text-text-faint mt-0.5">Application flow from sourcing to hire.</p>
            </div>

            {applicationsFailed ? (
              <Unavailable text={DATA_UNAVAILABLE} />
            ) : (
              <div className="flex flex-col sm:flex-row items-center gap-6 py-2">
                {/* SVG Tapered Funnel matching mockup design */}
                <div className="w-44 h-36 shrink-0 relative">
                  <svg viewBox="0 0 180 145" className="w-full h-full overflow-visible">
                    <defs>
                      <linearGradient id="funnel-applied" x1="0" y1="0" x2="1" y2="0">
                        <stop offset="0%" stopColor="#8b5cf6" />
                        <stop offset="100%" stopColor="#6366f1" />
                      </linearGradient>
                      <linearGradient id="funnel-screened" x1="0" y1="0" x2="1" y2="0">
                        <stop offset="0%" stopColor="#6366f1" />
                        <stop offset="100%" stopColor="#3b82f6" />
                      </linearGradient>
                      <linearGradient id="funnel-interviewed" x1="0" y1="0" x2="1" y2="0">
                        <stop offset="0%" stopColor="#06b6d4" />
                        <stop offset="100%" stopColor="#0ea5e9" />
                      </linearGradient>
                      <linearGradient id="funnel-offered" x1="0" y1="0" x2="1" y2="0">
                        <stop offset="0%" stopColor="#14b8a6" />
                        <stop offset="100%" stopColor="#10b981" />
                      </linearGradient>
                      <linearGradient id="funnel-hired" x1="0" y1="0" x2="1" y2="0">
                        <stop offset="0%" stopColor="#10b981" />
                        <stop offset="100%" stopColor="#22c55e" />
                      </linearGradient>
                    </defs>

                    {/* Stage 1: Applied */}
                    <polygon
                      points="10,0 170,0 156,26 24,26"
                      fill="url(#funnel-applied)"
                      className="cursor-pointer hover:opacity-90 transition-opacity"
                      onClick={() => navigate("/candidates")}
                    />

                    {/* Stage 2: Screened */}
                    <polygon
                      points="26,29 154,29 140,55 40,55"
                      fill="url(#funnel-screened)"
                      className="cursor-pointer hover:opacity-90 transition-opacity"
                      onClick={() => navigate("/candidates")}
                    />

                    {/* Stage 3: Interviewed */}
                    <polygon
                      points="42,58 138,58 124,84 56,84"
                      fill="url(#funnel-interviewed)"
                      className="cursor-pointer hover:opacity-90 transition-opacity"
                      onClick={() => navigate("/candidates")}
                    />

                    {/* Stage 4: Offered */}
                    <polygon
                      points="58,87 122,87 110,113 70,113"
                      fill="url(#funnel-offered)"
                      className="cursor-pointer hover:opacity-90 transition-opacity"
                      onClick={() => navigate("/candidates")}
                    />

                    {/* Stage 5: Hired */}
                    <polygon
                      points="72,116 108,116 98,142 82,142"
                      fill="url(#funnel-hired)"
                      className="cursor-pointer hover:opacity-90 transition-opacity"
                      onClick={() => navigate("/reports")}
                    />
                  </svg>
                </div>

                {/* Stage Legend & Live Counts */}
                <div className="flex-1 w-full space-y-2.5">
                  <div
                    onClick={() => navigate("/candidates")}
                    className="flex items-center justify-between text-xs cursor-pointer group hover:bg-surface-2 p-1 rounded-md transition-colors"
                  >
                    <div className="flex items-center gap-2">
                      <span className="w-2.5 h-2.5 rounded-full bg-violet-500" />
                      <span className="font-semibold text-text-muted group-hover:text-primary transition-colors">Applied</span>
                    </div>
                    <span className="font-bold text-text">{totalFunnelApplied}</span>
                  </div>
                  <div
                    onClick={() => navigate("/candidates")}
                    className="flex items-center justify-between text-xs cursor-pointer group hover:bg-surface-2 p-1 rounded-md transition-colors"
                  >
                    <div className="flex items-center gap-2">
                      <span className="w-2.5 h-2.5 rounded-full bg-indigo-500" />
                      <span className="font-semibold text-text-muted group-hover:text-primary transition-colors">Screened</span>
                    </div>
                    <span className="font-bold text-text">{stageScreened}</span>
                  </div>
                  <div
                    onClick={() => navigate("/candidates")}
                    className="flex items-center justify-between text-xs cursor-pointer group hover:bg-surface-2 p-1 rounded-md transition-colors"
                  >
                    <div className="flex items-center gap-2">
                      <span className="w-2.5 h-2.5 rounded-full bg-cyan-500" />
                      <span className="font-semibold text-text-muted group-hover:text-primary transition-colors">Interviewed</span>
                    </div>
                    <span className="font-bold text-text">{stageInterviewed}</span>
                  </div>
                  <div
                    onClick={() => navigate("/candidates")}
                    className="flex items-center justify-between text-xs cursor-pointer group hover:bg-surface-2 p-1 rounded-md transition-colors"
                  >
                    <div className="flex items-center gap-2">
                      <span className="w-2.5 h-2.5 rounded-full bg-teal-500" />
                      <span className="font-semibold text-text-muted group-hover:text-primary transition-colors">Offered</span>
                    </div>
                    <span className="font-bold text-text">{stageOffered}</span>
                  </div>
                  <div
                    onClick={() => navigate("/reports")}
                    className="flex items-center justify-between text-xs cursor-pointer group hover:bg-surface-2 p-1 rounded-md transition-colors"
                  >
                    <div className="flex items-center gap-2">
                      <span className="w-2.5 h-2.5 rounded-full bg-emerald-500" />
                      <span className="font-semibold text-text-muted group-hover:text-primary transition-colors">Hired</span>
                    </div>
                    <span className="font-bold text-emerald-500 font-extrabold">{stageHired}</span>
                  </div>
                </div>
              </div>
            )}

            {/* Rejections Bar */}
            <div className="border-t border-border pt-3">
              <h4 className="text-[10px] font-black text-text-faint uppercase tracking-wider mb-2">Historical Rejections</h4>
              <div className="grid grid-cols-2 sm:grid-cols-4 gap-1.5">
                {Object.entries(pipeline.rejections || {}).map(([label, count]) => (
                  <div key={label} className="p-2 bg-surface-2 rounded-lg border border-border text-center">
                    <span className="text-sm font-black text-danger block">{count}</span>
                    <span className="text-[8px] font-bold text-text-faint block uppercase truncate">{label.replace(" REJECTIONS", "").replace(" REJECTED", "")}</span>
                  </div>
                ))}
              </div>
            </div>
          </div>

          {/* Card 2: Hiring Trend SVG Area Chart */}
          <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 flex flex-col justify-between shadow-xs">
            <div className="flex items-center justify-between">
              <div>
                <h3 className="text-sm font-bold text-text">Hiring Trend</h3>
                <p className="text-xs text-text-faint mt-0.5">Applications created and hires over time.</p>
              </div>
              <div className="flex items-center gap-3 text-xs font-bold">
                <span className="flex items-center gap-1.5">
                  <span className="w-2.5 h-2.5 rounded-full bg-primary" />
                  <span className="text-text-muted text-[11px]">Applications</span>
                </span>
                <span className="flex items-center gap-1.5">
                  <span className="w-2.5 h-2.5 rounded-full bg-success" />
                  <span className="text-text-muted text-[11px]">Hires</span>
                </span>
              </div>
            </div>

            {applicationsFailed ? (
              <Unavailable text={DATA_UNAVAILABLE} className="h-48 flex items-center justify-center" />
            ) : (
              <div className="h-48 w-full relative">
                <svg viewBox="0 0 500 200" className="w-full h-full overflow-visible">
                  <defs>
                    <linearGradient id="gradient-cands" x1="0" y1="0" x2="0" y2="1">
                      <stop offset="0%" stopColor="var(--primary)" stopOpacity="0.25" />
                      <stop offset="100%" stopColor="var(--primary)" stopOpacity="0.0" />
                    </linearGradient>
                    <linearGradient id="gradient-hires" x1="0" y1="0" x2="0" y2="1">
                      <stop offset="0%" stopColor="var(--success)" stopOpacity="0.25" />
                      <stop offset="100%" stopColor="var(--success)" stopOpacity="0.0" />
                    </linearGradient>
                  </defs>

                  {/* Grid Lines */}
                  <line x1="0" y1="50" x2="500" y2="50" stroke="var(--border)" strokeWidth="0.5" strokeDasharray="4,4" />
                  <line x1="0" y1="100" x2="500" y2="100" stroke="var(--border)" strokeWidth="0.5" strokeDasharray="4,4" />
                  <line x1="0" y1="150" x2="500" y2="150" stroke="var(--border)" strokeWidth="0.5" strokeDasharray="4,4" />

                  {/* Paths */}
                  {(() => {
                    const candsList = Array.isArray(trends.candidates) ? trends.candidates : [];
                    const hiresList = Array.isArray(trends.hires) ? trends.hires : [];
                    const maxVal = Math.max(1, ...candsList, ...hiresList);
                    const candPoints = candsList.map((val, i) => ({
                      x: (i / Math.max(1, candsList.length - 1)) * 500,
                      y: 180 - (val / maxVal) * 140
                    }));
                    const hirePoints = hiresList.map((val, i) => ({
                      x: (i / Math.max(1, hiresList.length - 1)) * 500,
                      y: 180 - (val / maxVal) * 140
                    }));

                    const getBezierPath = (points) => {
                      if (points.length === 0) return "";
                      let d = `M ${points[0].x},${points[0].y}`;
                      for (let i = 0; i < points.length - 1; i++) {
                        const curr = points[i];
                        const next = points[i + 1];
                        const cpX1 = curr.x + (next.x - curr.x) / 2;
                        const cpY1 = curr.y;
                        const cpX2 = curr.x + (next.x - curr.x) / 2;
                        const cpY2 = next.y;
                        d += ` C ${cpX1},${cpY1} ${cpX2},${cpY2} ${next.x},${next.y}`;
                      }
                      return d;
                    };

                    const pointsCandsBezier = getBezierPath(candPoints);
                    const pointsHiresBezier = getBezierPath(hirePoints);
                    const fillCands = pointsCandsBezier ? `${pointsCandsBezier} L 500,180 L 0,180 Z` : "";
                    const fillHires = pointsHiresBezier ? `${pointsHiresBezier} L 500,180 L 0,180 Z` : "";

                    const peakIndex = candsList.reduce((maxIdx, val, i, arr) => val > arr[maxIdx] ? i : maxIdx, 0);
                    const peakPoint = candPoints[peakIndex] || { x: 250, y: 100 };
                    const peakVal = candsList[peakIndex] || 0;

                    return (
                      <>
                        {fillCands && <path d={fillCands} fill="url(#gradient-cands)" stroke="none" />}
                        {pointsCandsBezier && (
                          <path
                            d={pointsCandsBezier}
                            fill="none"
                            stroke="var(--primary)"
                            strokeWidth="3"
                          />
                        )}

                        {fillHires && <path d={fillHires} fill="url(#gradient-hires)" stroke="none" />}
                        {pointsHiresBezier && (
                          <path
                            d={pointsHiresBezier}
                            fill="none"
                            stroke="var(--success)"
                            strokeWidth="3"
                          />
                        )}

                        {candPoints.map((pt, i) => (
                          <circle
                            key={`c-${i}`}
                            cx={pt.x}
                            cy={pt.y}
                            r="3.5"
                            fill="var(--surface)"
                            stroke="var(--primary)"
                            strokeWidth="2.5"
                            className="transition-all duration-200 hover:r-5 cursor-pointer"
                          />
                        ))}
                        {hirePoints.map((pt, i) => (
                          <circle
                            key={`h-${i}`}
                            cx={pt.x}
                            cy={pt.y}
                            r="3.5"
                            fill="var(--surface)"
                            stroke="var(--success)"
                            strokeWidth="2.5"
                            className="transition-all duration-200 hover:r-5 cursor-pointer"
                          />
                        ))}

                        {candPoints.length > 0 && (
                          <g transform={`translate(${peakPoint.x}, ${peakPoint.y})`} className="cursor-default select-none">
                            <line x1="0" y1="0" x2="0" y2="-20" stroke="var(--primary)" strokeWidth="1.5" strokeDasharray="2,2" />
                            <circle cx="0" cy="0" r="5" fill="var(--primary-soft)" stroke="var(--primary)" strokeWidth="2" />
                            <g transform="translate(0, -32)">
                              <rect x="-20" y="-10" width="40" height="18" rx="5" fill="var(--surface)" stroke="var(--primary)" strokeWidth="1.5" />
                              <text x="0" y="3" fill="var(--text)" fontSize="9" fontWeight="bold" textAnchor="middle">{peakVal}</text>
                            </g>
                          </g>
                        )}
                      </>
                    );
                  })()}

                  {/* X Axis Labels */}
                  {(trends.labels || ["Jun", "Jul", "Aug", "Sep", "Oct", "Nov"]).map((label, idx, arr) => (
                    <text
                      key={idx}
                      x={(idx / Math.max(1, arr.length - 1)) * 500}
                      y="198"
                      fill="var(--text-faint)"
                      fontSize="10"
                      fontWeight="bold"
                      textAnchor={idx === 0 ? "start" : idx === arr.length - 1 ? "end" : "middle"}
                    >
                      {label}
                    </text>
                  ))}
                </svg>
              </div>
            )}

            <div className="text-center text-[11px] text-text-faint border-t border-border pt-2 font-medium">
              Peak activity at <strong>{trends.labels?.[trends.labels.length - 1] || "current month"}</strong>
            </div>
          </div>

          {/* Card 3: Today's Agenda */}
          <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 flex flex-col justify-between shadow-xs">
            <div className="flex items-center justify-between">
              <div>
                <h3 className="text-sm font-bold text-text">Today's Agenda</h3>
                <p className="text-xs text-text-faint mt-0.5">Scheduled interview rounds and meetings.</p>
              </div>
              <button
                onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
                className="text-xs text-primary font-bold hover:underline"
              >
                View All
              </button>
            </div>

            <div className="space-y-2.5 flex-1 overflow-y-auto max-h-60 pr-1">
              {interviews.length === 0 ? (
                <div className="py-8 text-center text-xs text-text-faint">No interviews scheduled for today</div>
              ) : (
                interviews.map((iv) => (
                  <div
                    key={iv.id || iv.interview_id}
                    onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
                    className="p-3 bg-surface-2 rounded-xl border border-border flex items-center justify-between hover:border-primary/50 transition-all cursor-pointer group"
                  >
                    <div className="flex items-center gap-3">
                      <span className="text-[11px] font-black text-primary bg-primary/10 px-2 py-1 rounded-md border border-primary/20">
                        {iv.start_time || "—"}
                      </span>
                      <div>
                        <h4 className="text-xs font-bold text-text group-hover:text-primary transition-colors">{iv.subject || "Interview Round"}</h4>
                        <p className="text-[11px] text-text-muted">{iv.candidate || iv.candidate_name || "Candidate"}</p>
                      </div>
                    </div>
                    <Video className="w-4 h-4 text-text-faint group-hover:text-primary transition-colors" />
                  </div>
                ))
              )}
            </div>

            <div className="p-2.5 rounded-xl bg-primary/10 border border-primary/20 text-xs text-primary flex items-center justify-between">
              <span>Next upcoming round starts soon</span>
              <button
                onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
                className="font-bold underline"
              >
                Join →
              </button>
            </div>
          </div>

        </div>
      )}

      {/* 6. Operational Details Row: Open Requirements Table, Active Interviews, Hiring at a Glance */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">

        {/* 1. Open Requirements (8) Table Card */}
        <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 shadow-xs flex flex-col justify-between">
          <div className="flex items-center justify-between">
            <div>
              <h3 className="text-sm font-bold text-text">Open Requirements (8)</h3>
              <p className="text-xs text-text-faint mt-0.5">Active requisition pipeline preview.</p>
            </div>
            <button
              onClick={() => navigate("/requirements")}
              className="text-xs text-primary font-bold hover:underline"
            >
              View All
            </button>
          </div>

          <div className="overflow-x-auto flex-1">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-border text-text-faint text-[10px] uppercase font-bold">
                  <th className="pb-2">Requirement</th>
                  <th className="pb-2">Type</th>
                  <th className="pb-2 text-center">Vacancies</th>
                  <th className="pb-2 text-right">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border font-medium">
                {openReqJobs.map((job) => (
                  <tr
                    key={job.id}
                    onClick={() => navigate(`/requirements`)}
                    className="hover:bg-surface-2 transition-colors cursor-pointer group"
                  >
                    <td className="py-2.5 font-bold text-text group-hover:text-primary transition-colors truncate max-w-[150px]">
                      {job.title}
                    </td>
                    <td className="py-2.5">
                      <span className="status-badge bg-blue-500/10 text-blue-500 font-bold text-[10px] px-2 py-0.5 rounded-full">
                        {String(job.employmentType || "Full-time").replace(/_/g, " ")}
                      </span>
                    </td>
                    <td className="py-2.5 text-center font-bold text-text">
                      {shown(job.numberOfPositions)}
                    </td>
                    <td className="py-2.5 text-right">
                      <span className="status-badge bg-emerald-500/10 text-emerald-500 font-bold text-[10px] px-2 py-0.5 rounded-full">
                        {String(job.status || "In Progress").replace(/_/g, " ")}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="border-t border-border pt-3 flex items-center justify-between text-xs">
            <span className="text-text-faint text-[11px]">Total Requisitions: <strong>{shown(metrics.active_requirements)}</strong></span>
            <button onClick={() => navigate("/requirements/new")} className="text-primary font-bold hover:underline">+ New Requisition</button>
          </div>
        </div>

        {/* 2. Active Interviews Counter Card */}
        <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 shadow-xs flex flex-col justify-between">
          <div className="flex items-center justify-between">
            <div>
              <h3 className="text-sm font-bold text-text">Active Interviews</h3>
              <p className="text-xs text-text-faint mt-0.5">Interview status breakdown for the week.</p>
            </div>
            <span className="text-[11px] font-bold text-text-faint uppercase">Weekly Status</span>
          </div>

          <div className="grid grid-cols-3 gap-3 pt-2">
            <div
              onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
              className="p-3 bg-surface-2 rounded-2xl text-center border border-border hover:border-primary/50 transition-all cursor-pointer"
            >
              <div className="text-2xl font-black text-primary" data-testid="glance-interviews-scheduled">{shown(metrics.interviews)}</div>
              <div className="text-[11px] font-bold text-text-muted mt-1">Scheduled</div>
            </div>
            <div
              onClick={() => navigate("/my-interviews?feedback=pending")}
              className="p-3 bg-surface-2 rounded-2xl text-center border border-border hover:border-warning/50 transition-all cursor-pointer"
            >
              <div className="text-2xl font-black text-warning" data-testid="glance-pending-eval">
                {failed.has("work_queue") ? "—" : shown(work_queue.find((q) => q.key === "feedback_pending")?.count)}
              </div>
              <div className="text-[11px] font-bold text-text-muted mt-1">Pending Eval</div>
            </div>
            <div
              onClick={() => navigate("/calendar")}
              className="p-3 bg-surface-2 rounded-2xl text-center border border-border hover:border-danger/50 transition-all cursor-pointer"
            >
              {/* No reschedule work queue exists in the backend (WorkQueue.java), so this is
                  shown as unavailable unless such a queue is actually returned. */}
              <div className="text-2xl font-black text-danger" data-testid="glance-reschedule">
                {failed.has("work_queue") ? "—" : shown(work_queue.find((q) => q.key?.includes("reschedule"))?.count)}
              </div>
              <div className="text-[11px] font-bold text-text-muted mt-1">Reschedule</div>
            </div>
          </div>

          <div className="p-3 rounded-xl bg-surface-2 border border-border space-y-1.5 text-xs">
            <div className="flex items-center gap-1.5 font-bold text-text">
              <CheckCircle2 className="w-4 h-4 text-emerald-500" />
              <span>Interview SLA Standard</span>
            </div>
            <p className="text-[11px] text-text-muted">
              Submit panel feedback within 24 hours of evaluation to keep candidate velocity on track.
            </p>
          </div>
        </div>

        {/* 3. Hiring at a Glance (Donut Chart) */}
        <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 shadow-xs flex flex-col justify-between">
          <div className="flex items-center justify-between">
            <div>
              <h3 className="text-sm font-bold text-text">Hiring at a Glance</h3>
              <p className="text-xs text-text-faint mt-0.5">Distribution across employment models.</p>
            </div>
            <span className="text-xs font-bold text-primary" data-testid="glance-hired">{shown(metrics.offers_accepted)} Hired</span>
          </div>

          <div className="flex items-center gap-4 py-2">
            {/* Radial Donut SVG */}
            <div className="relative w-32 h-32 shrink-0">
              <svg viewBox="0 0 36 36" className="w-full h-full transform -rotate-90">
                <path className="text-border" strokeWidth="4.5" stroke="currentColor" fill="none" d="M18 2.0845 a 15.9155 15.9155 0 0 1 0 31.831 a 15.9155 15.9155 0 0 1 0 -31.831"/>
                {donutSegments.map((s) => (
                  <path
                    key={s.label}
                    data-testid="donut-segment"
                    data-label={s.label}
                    stroke={s.color}
                    strokeWidth="4.5"
                    strokeDasharray={`${s.pct}, 100`}
                    strokeDashoffset={-s.offset}
                    strokeLinecap="round"
                    fill="none"
                    d="M18 2.0845 a 15.9155 15.9155 0 0 1 0 31.831 a 15.9155 15.9155 0 0 1 0 -31.831"
                  />
                ))}
              </svg>
              <div className="absolute inset-0 flex flex-col items-center justify-center text-center">
                <span className="text-base font-black text-text leading-none">{shown(metrics.offers_accepted)}</span>
                <span className="text-[10px] font-bold text-text-faint leading-none mt-0.5">Hired</span>
              </div>
            </div>

            {/* Legend */}
            <div className="space-y-1.5 text-xs font-medium flex-1">
              <div className="flex items-center justify-between">
                <span className="flex items-center gap-1.5"><span className="w-2.5 h-2.5 rounded-full bg-violet-500" /><span className="text-text-muted">Full-time</span></span>
                <span className="font-bold text-text">{empLegendValue("Full-time")}</span>
              </div>
              <div className="flex items-center justify-between">
                <span className="flex items-center gap-1.5"><span className="w-2.5 h-2.5 rounded-full bg-sky-400" /><span className="text-text-muted">Contract</span></span>
                <span className="font-bold text-text">{empLegendValue("Contract")}</span>
              </div>
              <div className="flex items-center justify-between">
                <span className="flex items-center gap-1.5"><span className="w-2.5 h-2.5 rounded-full bg-amber-400" /><span className="text-text-muted">Internship</span></span>
                <span className="font-bold text-text">{empLegendValue("Internship")}</span>
              </div>
              <div className="flex items-center justify-between">
                <span className="flex items-center gap-1.5"><span className="w-2.5 h-2.5 rounded-full bg-emerald-500" /><span className="text-text-muted">Freelancer</span></span>
                <span className="font-bold text-text">{empLegendValue("Freelancer")}</span>
              </div>
            </div>
          </div>

          <div className="border-t border-border pt-3 text-center">
            <button onClick={() => navigate("/reports")} className="text-primary font-bold text-xs hover:underline">View Detailed Employment Report →</button>
          </div>
        </div>

      </div>

      {/* 7. Upcoming Interviews & Audit Feed / Guidance */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        {/* Interviews list */}
        <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 shadow-xs" data-testid="upcoming-interviews-section">
          <div className="flex items-center justify-between">
            <div>
              <h3 className="text-sm font-bold text-text">Upcoming interviews</h3>
              <p className="text-xs text-text-faint mt-0.5">Recruiter & panelist rounds scheduled for next 7 days.</p>
            </div>
            <button
              onClick={() => navigate(auth?.has?.(PERM.IV_SCHED) ? "/calendar" : "/my-interviews")}
              className="text-xs text-primary font-bold hover:underline flex items-center gap-1"
            >
              <span>{auth?.has?.(PERM.IV_SCHED) ? "Open Calendar" : "Open My Interviews"}</span>
              <span>→</span>
            </button>
          </div>
          <div className="space-y-3">
            {interviews.map((item) => (
              <div key={item.id} className="p-3.5 bg-surface-2 border border-border rounded-xl flex items-center justify-between hover:border-border-strong transition-all">
                <div className="flex items-center gap-3">
                  <div className="w-10 h-10 rounded-lg bg-primary-soft text-primary flex flex-col items-center justify-center shrink-0 border border-primary/20">
                    <span className="text-[10px] font-bold uppercase">{item.start_date ? item.start_date.split("-")[1] : "Nov"}</span>
                    <span className="text-xs font-black">{item.start_date ? item.start_date.split("-")[2] : "10"}</span>
                  </div>
                  <div>
                    <h4 className="text-xs font-bold text-text">{item.candidate}</h4>
                    <p className="text-[11px] text-text-muted">{item.subject}</p>
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  <span className="text-xs font-bold text-text-muted flex items-center gap-1 bg-surface px-2 py-1 rounded-md border border-border">
                    <Clock className="w-3.5 h-3.5 text-text-faint" />
                    {item.start_time}
                  </span>
                </div>
              </div>
            ))}
            {interviews.length === 0 && (
              <Unavailable
                text={failed.has("interviews") ? DATA_UNAVAILABLE : "No interviews scheduled for the next 7 days."}
              />
            )}
          </div>
        </div>

        {/* Audit & Compliance Activity Feed (Admin/Recruiter/HM) OR Interviewer Guidance */}
        {!isInterviewerView ? (
          <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 shadow-xs" data-testid="audit-activity-section">
            <div className="flex items-center justify-between">
              <div>
                <h3 className="text-sm font-bold text-text">Audit & compliance log</h3>
                <p className="text-xs text-text-faint mt-0.5">Global audit trail of recruitment state changes.</p>
              </div>
              <button
                onClick={() => navigate("/audit")}
                className="text-xs text-primary font-bold hover:underline flex items-center gap-1"
              >
                <span>Open Audit Trail</span>
                <span>→</span>
              </button>
            </div>
            <div className="space-y-4 relative before:absolute before:left-3 before:top-2 before:bottom-2 before:w-0.5 before:bg-border max-h-72 overflow-y-auto pr-2">
              {activity.map((log) => (
                <div key={log.id} className="flex gap-3 items-start relative pl-1">
                  <div className="w-4 h-4 rounded-full bg-surface border-2 border-primary flex items-center justify-center shrink-0 z-10 mt-0.5">
                    <span className="w-1.5 h-1.5 rounded-full bg-primary" />
                  </div>
                  <div className="flex-1 min-w-0">
                    <div className="text-xs text-text-muted">
                      <strong className="text-text font-bold">{log.actor_name}</strong> {String(log.action || "").replace(/_/g, " ")}{" "}
                      <strong className="text-text font-semibold">{log.new_value || log.detail}</strong>
                    </div>
                    <span className="text-[10px] text-text-faint block mt-0.5">{fmtDate(log.created_at)}</span>
                  </div>
                </div>
              ))}
              {activity.length === 0 && (
                <Unavailable
                  text={failed.has("activity") ? DATA_UNAVAILABLE : pendingSync.has("activity") ? SYNC_PENDING : "No recent activity logged."}
                />
              )}
            </div>
          </div>
        ) : (
          /* Interviewer Feedback Checklist & Guidance Card */
          <div className="p-6 bg-surface border border-border rounded-2xl space-y-4 shadow-xs" data-testid="interviewer-guidance-card">
            <div>
              <h3 className="text-sm font-bold text-text">Interview Panelist Guidance</h3>
              <p className="text-xs text-text-faint mt-0.5">Evaluation criteria and scorecard standards.</p>
            </div>
            <div className="space-y-3">
              <div className="p-3.5 bg-surface-2 border border-border rounded-xl space-y-2">
                <div className="flex items-center gap-2 text-xs font-bold text-text">
                  <CheckCircle2 className="w-4 h-4 text-emerald-500" />
                  <span>Prompt Scorecard Submission</span>
                </div>
                <p className="text-[11px] text-text-muted">
                  Please submit your interview feedback within 24 hours of round completion to keep candidate velocity on track.
                </p>
              </div>
              <div className="p-3.5 bg-surface-2 border border-border rounded-xl space-y-2">
                <div className="flex items-center gap-2 text-xs font-bold text-text">
                  <ClipboardList className="w-4 h-4 text-primary" />
                  <span>Structured Competency Ratings</span>
                </div>
                <p className="text-[11px] text-text-muted">
                  Evaluate core technical competencies, problem solving, system design aptitude, and team communication.
                </p>
              </div>
              <button
                onClick={() => navigate("/my-interviews?feedback=pending")}
                className="w-full btn btn-sm btn-primary flex items-center justify-center gap-1.5 text-xs font-semibold mt-2"
              >
                <span>View My Pending Scorecards</span>
                <ChevronRight className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}

const colorMap = {
  indigo: "bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border-indigo-500/20",
  violet: "bg-violet-500/10 text-violet-600 dark:text-violet-400 border-violet-500/20",
  blue: "bg-blue-500/10 text-blue-600 dark:text-blue-400 border-blue-500/20",
  amber: "bg-amber-500/10 text-amber-600 dark:text-amber-400 border-amber-500/20",
  emerald: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
  cyan: "bg-cyan-500/10 text-cyan-600 dark:text-cyan-400 border-cyan-500/20"
};

const bgGlowMap = {
  indigo: "bg-indigo-500",
  violet: "bg-violet-500",
  blue: "bg-blue-500",
  amber: "bg-amber-500",
  emerald: "bg-emerald-500",
  cyan: "bg-cyan-500"
};

function renderSubtext(sub) {
  if (!sub) return null;
  const trendMatch = sub.match(/^([+-]\d+(?:\.\d+)?%?)/);
  if (trendMatch) {
    const trendVal = trendMatch[1];
    const rest = sub.replace(trendVal, "").trim();
    const isPositive = trendVal.startsWith("+");
    return (
      <div className="flex items-center gap-1.5 mt-2">
        <span className={`inline-flex items-center text-[10px] font-black px-1.5 py-0.5 rounded-md ${
          isPositive ? "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400" : "bg-danger/10 text-danger"
        }`}>
          {isPositive ? "↑" : "↓"} {trendVal.replace("+", "")}
        </span>
        <span className="text-[10px] text-text-faint font-semibold">{rest}</span>
      </div>
    );
  }
  return <span className="text-[10px] text-text-faint block mt-2 font-semibold">{sub}</span>;
}

function KPICard({ icon: Icon, label, value, sub, color, onClick }) {
  return (
    <div
      onClick={onClick}
      className={`dashboard-kpi-card relative overflow-hidden group ${onClick ? "cursor-pointer hover:border-primary/60" : ""}`}
    >
      <div className={`absolute -right-6 -bottom-6 w-16 h-16 rounded-full blur-xl opacity-15 transition-all duration-300 group-hover:scale-150 ${bgGlowMap[color] || "bg-primary"}`} />
      
      <div>
        <div className={`w-9 h-9 rounded-xl flex items-center justify-center border ${colorMap[color] || colorMap.indigo} shadow-2xs`}>
          <Icon className="w-5 h-5" />
        </div>
        <div className="mt-4">
          <span className="text-[10px] font-black text-text-faint uppercase tracking-wider block">{label}</span>
          <span className="text-2xl font-black text-text tracking-tight block mt-1">{value}</span>
        </div>
      </div>
      <div>
        {renderSubtext(sub)}
      </div>
    </div>
  );
}
