import { useMemo } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { Briefcase, GitPullRequest, TrendingUp, TrendingDown, Mail, Award, CheckCircle2, Tag, ArrowLeft, Edit3, UserCheck } from "lucide-react";
import { api } from "../lib/api.js";
import { useAsync } from "../hooks/useAsync.js";
import { actionLabel, jobStatusColor, jobStatusLabel, isFresherReq, payPeriod, PERM } from "../lib/constants.js";
import { fmtDate, fmtDateTime } from "../lib/format.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { Button } from "../components/ui/Button.jsx";
import { DataTable } from "../components/ui/DataTable.jsx";
import { MetricSkeleton, CardSkeleton } from "../components/ui/Skeletons.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";
import BarChart from "../components/ui/BarChart.jsx";
import CandidateDetailModal from "../modals/CandidateDetailModal.jsx";
import { loadRequirementReport } from "../lib/requirementReport.js";

const colorMap = {
  indigo: "bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border-indigo-500/20",
  green: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
  cyan: "bg-cyan-500/10 text-cyan-600 dark:text-cyan-400 border-cyan-500/20",
  violet: "bg-violet-500/10 text-violet-600 dark:text-violet-400 border-violet-500/20",
  blue: "bg-blue-500/10 text-blue-600 dark:text-blue-400 border-blue-500/20",
  amber: "bg-amber-500/10 text-amber-600 dark:text-amber-400 border-amber-500/20",
  red: "bg-red-500/10 text-red-600 dark:text-red-400 border-red-500/20",
};

const bgGlowMap = {
  indigo: "bg-indigo-500",
  green: "bg-emerald-500",
  cyan: "bg-cyan-500",
  violet: "bg-violet-500",
  blue: "bg-blue-500",
  amber: "bg-amber-500",
  red: "bg-red-500",
};

function renderSubtext(sub) {
  if (!sub) return null;
  const trendMatch = sub.match(/^([+-]?\d+(?:\.\d+)?%?)/);
  if (trendMatch && (sub.startsWith("+") || sub.startsWith("-") || sub.includes("%"))) {
    const trendVal = trendMatch[1];
    const rest = sub.replace(trendVal, "").trim();
    const isPositive = !trendVal.startsWith("-") && !sub.toLowerCase().includes("reject");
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

function MetricTile({ icon: Icon, label, value, sub, color = "indigo" }) {
  return (
    <div className="p-5 rounded-2xl border border-border bg-surface shadow-xs flex flex-col justify-between hover:border-border-strong hover:shadow-md transition-all duration-200 relative overflow-hidden group">
      <div className={`absolute -right-6 -bottom-6 w-16 h-16 rounded-full blur-xl opacity-15 transition-all duration-300 group-hover:scale-150 ${bgGlowMap[color] || bgGlowMap.indigo}`} />
      
      <div>
        <div className={`w-9 h-9 rounded-xl flex items-center justify-center border mb-4 ${colorMap[color] || colorMap.indigo} shadow-2xs`}>
          <Icon className="w-5 h-5" />
        </div>
        <div>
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

const money = (v) => v || "—";

const NOT_MIGRATED = "Not migrated yet";

// Job Service returns its own JobResponse (title, status, minSalary…); the
// legacy report used the Python field names. Read the Java fields, falling
// back to the legacy ones so either shape renders.
function jobView(job, recruiters) {
  const assigned = recruiters?.length;
  return {
    id: job.id,
    role: job.title ?? job.role,
    client: job.client,
    location: job.location,
    created: job.createdAt ?? job.date_created,
    status: job.status ?? job.job_status,
    type: job.employmentType ?? job.job_type,
    mode: job.workMode ?? job.mode,
    expMin: job.minExperienceYears ?? job.experience_min,
    expMax: job.maxExperienceYears ?? job.experience_max,
    budgetMin: job.minSalary ?? job.budget_min,
    budgetMax: job.maxSalary ?? job.budget_max,
    positions: job.numberOfPositions ?? job.no_of_positions,
    department: job.department,
    recruiter: job.recruiter ?? (assigned ? `${assigned} recruiter(s) assigned` : null),
    hiringManager: job.hiring_manager ?? (job.hiringManagerUserId != null ? `User #${job.hiringManagerUserId}` : null),
  };
}

export default function RequirementReport() {
  const { id } = useParams();
  const navigate = useNavigate();
  const auth = useAuth();
  const { openModal } = useModal();
  const { data, loading, error } = useAsync(
    () => loadRequirementReport(id),
    [id]
  );

  const canJob = auth.has(PERM.JOB);

  const recruiterCols = useMemo(
    () => [
      { accessorKey: "recruiter", header: "Recruiter", cell: ({ row }) => <span className="font-bold text-xs text-text">{row.original.recruiter}</span> },
      { accessorKey: "total", header: "Total", cell: ({ row }) => <span className="text-xs text-text">{row.original.total}</span> },
      { accessorKey: "in_pipeline", header: "In Pipeline", cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.in_pipeline}</span> },
      { accessorKey: "progressed", header: "Progressed", cell: ({ row }) => <span className="text-xs text-emerald-600 font-semibold">{row.original.progressed}</span> },
      { accessorKey: "rejected", header: "Rejected", cell: ({ row }) => <span className="text-xs text-red-500 font-semibold">{row.original.rejected}</span> },
    ],
    []
  );

  const offerCols = useMemo(
    () => [
      { accessorKey: "candidate_name", header: "Candidate", cell: ({ row }) => <span className="font-bold text-xs text-text">{row.original.candidate_name}</span> },
      { accessorKey: "amount", header: "Amount", cell: ({ row }) => <span className="text-xs text-text">{row.original.amount != null ? `${row.original.currency} ${Number(row.original.amount).toLocaleString("en-IN")}` : "—"}</span> },
      { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge text={row.original.status} color={{ ACCEPTED: "green", Accepted: "green", DECLINED: "red", Declined: "red", WITHDRAWN: "gray", Withdrawn: "gray" }[row.original.status] || "amber"} /> },
      { accessorKey: "employment_type", header: "Type", cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.employment_type || "—"}</span> },
      { accessorKey: "created_by", header: "Raised By", cell: ({ row }) => <span className="text-xs text-text-faint">{row.original.created_by || "—"}</span> },
      { accessorKey: "created_at", header: "Raised", cell: ({ row }) => <span className="text-xs text-text-faint">{fmtDateTime(row.original.created_at) || "—"}</span> },
    ],
    []
  );

  const rosterCols = useMemo(
    () => [
      { accessorKey: "id", header: "#", cell: ({ row }) => <span className="text-xs text-text-faint">#{row.original.id}</span> },
      {
        accessorKey: "name",
        header: "Name",
        cell: ({ row }) => (
          <div>
            <a
              href="#"
              onClick={(e) => {
                e.preventDefault();
                openModal((close) => <CandidateDetailModal id={row.original.id} onClose={close} />);
              }}
              className="font-bold text-xs text-text hover:text-indigo-600 transition-colors"
            >
              {row.original.name}
            </a>
            <div className="text-[11.5px] text-text-faint">{row.original.email || "—"}</div>
          </div>
        ),
      },
      { accessorKey: "position", header: "Position", cell: ({ row }) => <span className="text-xs text-text">{row.original.position || "—"}</span> },
      { accessorKey: "experience", header: "Exp", cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.experience || "—"}</span> },
      { accessorKey: "stage", header: "Stage", cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.stage}</span> },
      { accessorKey: "status", header: "Status", cell: ({ row }) => <StatusBadge text={row.original.status} /> },
      { accessorKey: "recruiter", header: "Recruiter", cell: ({ row }) => <span className="text-xs text-text-faint">{row.original.recruiter}</span> },
      { accessorKey: "date_created", header: "Submitted", cell: ({ row }) => <span className="text-xs text-text-faint">{fmtDate(row.original.date_created)}</span> },
    ],
    [openModal]
  );

  if (loading) {
    return (
      <div className="space-y-6">
        <MetricSkeleton />
        <CardSkeleton />
      </div>
    );
  }

  if (error) return <ErrorBox err={error} />;

  const { job: rawJob, recruiters, unavailable = [], totals: t, funnel, by_recruiter, offers, candidates } = data;
  const job = jobView(rawJob, recruiters);
  // Pipeline/offer/activity sections come from services not migrated yet; the
  // Java report lists them in `unavailable` instead of sending made-up numbers.
  const pipelineReady = Boolean(t);

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-1.5 text-xs text-text-faint mb-1">
            <Link to="/requirements" className="hover:text-indigo-600 transition-colors">Requirements</Link>
            <span>/</span>
            <span className="font-semibold text-text">#{job.id} Report</span>
          </div>
          <h1 className="text-xl font-bold text-text">{job.role || "Untitled role"}</h1>
          <p className="text-xs text-text-muted mt-0.5">
            {job.client || "—"} · {job.location || "—"} · posted {fmtDate(job.created)}
            {pipelineReady && t.days_open !== null && ` · open ${t.days_open} day${t.days_open === 1 ? "" : "s"}`}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <StatusBadge text={jobStatusLabel(job.status)} color={jobStatusColor(job.status)} />
          <Button variant="outline" icon={ArrowLeft} onClick={() => navigate("/requirements")}>
            Back
          </Button>
          {canJob && (
            <Button variant="primary" icon={Edit3} onClick={() => navigate(`/requirements/${job.id}/edit`)}>
              Edit Requirement
            </Button>
          )}
        </div>
      </div>

      {!pipelineReady && (
        <ReportCard title={NOT_MIGRATED} sub="These report sections depend on services that have not been migrated to Java yet.">
          <ul className="text-xs text-text-muted space-y-1">
            {unavailable.map((u) => (
              <li key={u.section}>
                <span className="font-semibold text-text">{u.section}</span> — {u.reason}
              </li>
            ))}
          </ul>
        </ReportCard>
      )}

      {pipelineReady && (<>
      {/* Metrics */}
      <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-4 lg:grid-cols-4 gap-4">
        <MetricTile icon={Briefcase} label="Candidates Submitted" value={t.candidates} sub={t.positions ? `${t.submission_rate}% of ${t.positions} seat(s)` : "No seat count"} color="violet" />
        <MetricTile icon={UserCheck} label="Screened" value={t.screened} sub={`${t.screening_rate}% · ${t.pending_screening} awaiting screening`} color="cyan" />
        <MetricTile icon={GitPullRequest} label="In Pipeline" value={t.in_pipeline} sub="Still moving" color="blue" />
        <MetricTile icon={TrendingUp} label="Progressed" value={t.progressed} sub="Cleared stage" color="green" />
        <MetricTile icon={TrendingDown} label="Rejected / Dropped" value={t.rejected} sub="Out of process" color="red" />
        <MetricTile icon={Mail} label="Offers Made" value={t.offers_made} sub={`${t.offers_pending} pending`} color="amber" />
        <MetricTile icon={Award} label="Offers Accepted" value={t.offers_accepted} sub={`${t.offer_acceptance_rate}% acceptance`} color="green" />
        <MetricTile icon={CheckCircle2} label="Seats Filled" value={t.positions ? `${t.filled}/${t.positions}` : t.filled} sub={t.positions ? `${t.remaining} open` : "No seat count"} color="cyan" />
        <MetricTile icon={Tag} label="Pipeline Changes" value={t.pipeline_changes} sub="Logged moves" color="indigo" />
      </div>
      </>)}

      {/* Report Cards Grid */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        {pipelineReady && (
        <ReportCard title="Pipeline Stage Distribution" sub="Distribution of candidates across pipeline stages today.">
          <BarChart
            items={funnel.map((f) => {
              const total = t.candidates || 1;
              const pct = Math.round((f.count / total) * 100);
              return { label: f.stage, count: f.count, note: `${pct}%` };
            })}
            labelW={130}
            emptyMsg="No candidates submitted against this requirement yet."
          />
        </ReportCard>
        )}

        <ReportCard title="Requisition Snapshot" sub="What recruiters are screening against.">
          <dl className="grid grid-cols-2 gap-x-4 gap-y-2 text-xs">
            <dt className="text-text-muted font-semibold">Type / Mode</dt>
            <dd className="text-text font-medium">{job.type || "—"} · {job.mode || "—"}</dd>
            <dt className="text-text-muted font-semibold">Experience</dt>
            <dd className="text-text font-medium">{job.expMin ?? "?"}–{job.expMax ?? "?"} yrs</dd>
            <dt className="text-text-muted font-semibold">Budget</dt>
            <dd className="text-text font-medium">{money(job.budgetMin)} – {money(job.budgetMax)}</dd>
            <dt className="text-text-muted font-semibold">Openings Left</dt>
            <dd className="text-text font-bold text-indigo-600 dark:text-indigo-400">{job.positions ?? "—"}</dd>
            <dt className="text-text-muted font-semibold">Assigned To</dt>
            <dd className="text-text font-medium">{job.recruiter || "Unassigned"}</dd>
            <dt className="text-text-muted font-semibold">Department</dt>
            <dd className="text-text font-medium">{job.department || "—"}</dd>
            <dt className="text-text-muted font-semibold">Hiring Manager</dt>
            <dd className="text-text font-medium">{job.hiringManager || "Unassigned"}</dd>
          </dl>
        </ReportCard>
      </div>

      {pipelineReady && (<>
      {/* Recruiter Breakdown */}
      <ReportCard title="Recruiter Submissions Breakdown" sub="Candidate submissions by assigned recruiter.">
        <DataTable data={by_recruiter} columns={recruiterCols} pageSize={10} enableColumnToggle={false} />
      </ReportCard>

      {/* Offers List */}
      <ReportCard title="Offers Summary" sub={`${t.offers_made} raised · ${t.offers_accepted} accepted`}>
        <DataTable data={offers} columns={offerCols} pageSize={10} enableColumnToggle={false} />
      </ReportCard>

      {/* Candidate Roster */}
      <ReportCard title="Candidate Roster" sub={`Every candidate submitted against #${job.id}`}>
        <DataTable data={candidates} columns={rosterCols} pageSize={15} />
      </ReportCard>
      </>)}
    </div>
  );
}

function ReportCard({ title, sub, children }) {
  return (
    <div className="p-6 rounded-2xl border border-border bg-surface shadow-sm flex flex-col justify-between space-y-4 hover:border-border-strong transition-all duration-200">
      <div>
        <h3 className="text-sm font-bold text-text">{title}</h3>
        {sub && <p className="text-xs text-text-faint mt-0.5 leading-normal">{sub}</p>}
      </div>
      <div className="flex-1 mt-2">
        {children}
      </div>
    </div>
  );
}
