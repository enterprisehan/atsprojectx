import { api, unwrap } from "./api.js";
import { applicationStatusLabel } from "./constants.js";
import {
  FUNNEL_STAGES,
  isRejected,
  isOffer,
  isHired,
  isScreened,
  isInterviewed,
  isOffered,
} from "./statusCatalog.js";

const PROGRESS_STATUSES = new Set([
  "SCREENING_SELECTED",
  "JD_CONFIRMED",
  "L1_SELECTED",
  "L2_SELECTED",
  "SELECTED",
  "RATE_CARD_ACCEPTED",
  "OFFER_ACCEPTED",
  "ON_BOARDED",
  "MOVED_TO_HRMS",
  "MOVED_TO_FREELANCER",
]);

function formatSourceLabel(raw) {
  if (!raw) return "Direct / Recruiter Sourced";
  const s = String(raw).trim();
  if (/^RECRUITER_SOURCED$/i.test(s)) return "Recruiter Sourced";
  if (/^CAREER_PORTAL$|^PORTAL$/i.test(s)) return "Career Portal";
  if (/^DIRECT_SOURCED$|^DIRECT$/i.test(s)) return "Direct Application";
  if (/REFERRAL/i.test(s)) return "Employee Referral";
  if (/LINKEDIN/i.test(s)) return "LinkedIn";
  if (/AGENCY/i.test(s)) return "External Agency";
  if (/PORTAL|DIRECT|INTERNAL/i.test(s)) return "Direct / Recruiter Sourced";
  return s.charAt(0).toUpperCase() + s.slice(1).replace(/_/g, " ");
}

// FUNNEL_STAGES now comes from the shared statusCatalog; re-exported for any
// existing importer.
export { FUNNEL_STAGES };

export async function loadAnalyticsOverview(dateRange = "all") {
  const [jobsRes, appsRes, recOptsRes, interviewsRes] = await Promise.all([
    api.get("/jobs?size=1000").catch(() => null),
    api.get("/applications").catch(() => null),
    api.get("/users/recruiter-options").catch(() => null),
    api.get("/interviews?size=1000").catch(() => null),
  ]);

  const jobsData = unwrap(jobsRes) || jobsRes?.data || jobsRes;
  const rawJobsAll = Array.isArray(jobsData?.items) ? jobsData.items : Array.isArray(jobsData) ? jobsData : [];

  const rawAppsAll = unwrap(appsRes) || (Array.isArray(appsRes?.data) ? appsRes.data : Array.isArray(appsRes) ? appsRes : []);

  // Dynamic date range cutoff filter
  const now = Date.now();
  let cutoff = 0;
  if (dateRange === "30d") cutoff = now - 30 * 86400 * 1000;
  else if (dateRange === "3m") cutoff = now - 90 * 86400 * 1000;
  else if (dateRange === "6m") cutoff = now - 180 * 86400 * 1000;
  else if (dateRange === "1y") cutoff = now - 365 * 86400 * 1000;

  const rawAppsFiltered = cutoff > 0
    ? rawAppsAll.filter((a) => {
        const t = new Date(a.createdAt || a.updatedAt || 0).getTime();
        return isNaN(t) || t >= cutoff;
      })
    : rawAppsAll;
  const rawApps = rawAppsFiltered.length > 0 ? rawAppsFiltered : rawAppsAll;

  const rawJobsFiltered = cutoff > 0
    ? rawJobsAll.filter((j) => {
        const t = new Date(j.createdAt || j.dateCreated || 0).getTime();
        return isNaN(t) || t >= cutoff;
      })
    : rawJobsAll;
  const rawJobs = rawJobsFiltered.length > 0 ? rawJobsFiltered : rawJobsAll;

  const totalJobs = rawJobs.length;
  const activeJobs = rawJobs.filter((j) => (j.status ?? j.job_status) === "ACTIVE").length;
  const openPositions = rawJobs
    .filter((j) => (j.status ?? j.job_status) === "ACTIVE")
    .reduce((sum, j) => sum + (Number(j.numberOfPositions ?? j.no_of_positions) || 0), 0);

  const jobClientMap = new Map();
  for (const j of rawJobs) {
    if (j.id && j.client) {
      jobClientMap.set(j.id, j.client);
    }
  }

  const userNames = new Map();
  const opts = recOptsRes?.data?.options || recOptsRes?.options || (Array.isArray(recOptsRes?.data) ? recOptsRes.data : []);
  for (const o of opts) {
    if (o.id && o.name) {
      userNames.set(Number(o.id), o.name);
    }
  }

  const resolveRecruiter = (nameStr, userId) => {
    if (userId && userNames.has(Number(userId))) return userNames.get(Number(userId));
    if (nameStr && !nameStr.startsWith("User #")) return nameStr;
    return nameStr || (userId ? `User #${userId}` : "Unassigned");
  };

  const totalCandidates = rawApps.length;
  const positive = rawApps.filter((a) => PROGRESS_STATUSES.has(a.status)).length;
  const negative = rawApps.filter((a) => isRejected(a.status)).length;
  const offers = rawApps.filter((a) => isOffer(a.status)).length;
  const hiredCount = rawApps.filter((a) => a.status === "ON_BOARDED" || a.status === "MOVED_TO_HRMS" || a.status === "MOVED_TO_FREELANCER").length;
  const inPipeline = Math.max(0, totalCandidates - negative - hiredCount);

  const positiveRate = totalCandidates > 0 ? Math.round((positive / totalCandidates) * 100) : 0;
  const rejectionRate = totalCandidates > 0 ? Math.round((negative / totalCandidates) * 100) : 0;

  // by_client
  const clientCounts = new Map();
  for (const a of rawApps) {
    const client = (a.jobId && jobClientMap.get(a.jobId)) || a.client || "Direct / Internal";
    clientCounts.set(client, (clientCounts.get(client) || 0) + 1);
  }
  const by_client = Array.from(clientCounts.entries()).map(([label, count]) => ({ label, count }));

  // funnel
  const funnel = FUNNEL_STAGES.map(({ stage, statuses }) => ({
    stage,
    count: rawApps.filter((a) => statuses.includes(a.status)).length,
  }));

  // by_status
  const statusCounts = new Map();
  for (const a of rawApps) {
    const label = applicationStatusLabel(a.status) || a.status || "Unknown";
    statusCounts.set(label, (statusCounts.get(label) || 0) + 1);
  }
  const by_status = Array.from(statusCounts.entries())
    .map(([label, count]) => ({ label, count }))
    .sort((a, b) => b.count - a.count);

  // by_recruiter and benchmarks
  const recruiterMap = new Map();
  for (const a of rawApps) {
    const recName = resolveRecruiter(a.recruiter, a.recruiterUserId);
    if (!recruiterMap.has(recName)) {
      recruiterMap.set(recName, {
        recruiter: recName,
        submissions: 0,
        positive: 0,
        offers: 0,
      });
    }
    const r = recruiterMap.get(recName);
    r.submissions += 1;
    if (PROGRESS_STATUSES.has(a.status)) r.positive += 1;
    if (isOffer(a.status)) r.offers += 1;
  }

  const recruiter_benchmarks = Array.from(recruiterMap.values())
    .map((r) => ({
      ...r,
      conversion_rate: r.submissions > 0 ? Math.round((r.positive / r.submissions) * 100) : 0,
    }))
    .sort((a, b) => b.submissions - a.submissions);

  const by_recruiter = recruiter_benchmarks.map((r) => ({
    label: r.recruiter,
    count: r.submissions,
  }));

  // sources (fully dynamic from actual application.source)
  const sourceMap = new Map();
  for (const a of rawApps) {
    const label = formatSourceLabel(a.source);
    if (!sourceMap.has(label)) {
      sourceMap.set(label, {
        label,
        count: 0,
        positive: 0,
        offers: 0,
      });
    }
    const s = sourceMap.get(label);
    s.count += 1;
    if (PROGRESS_STATUSES.has(a.status)) s.positive += 1;
    if (isOffer(a.status)) s.offers += 1;
  }

  const sources = Array.from(sourceMap.values())
    .map((s) => ({
      label: s.label,
      count: s.count,
      positive: s.positive,
      offers: s.offers,
      note: totalCandidates > 0 ? `${Math.round((s.count / totalCandidates) * 100)}%` : "0%",
      conversion_rate: s.count > 0 ? `${Math.round((s.positive / s.count) * 100)}%` : "0%",
    }))
    .sort((a, b) => b.count - a.count);

  // SLA calculations from real DB timestamps
  const jobAges = rawJobs
    .map((j) => {
      const d = new Date(j.createdAt || j.date_created || j.dateCreated).getTime();
      return !isNaN(d) ? Math.max(0, (now - d) / (1000 * 60 * 60 * 24)) : null;
    })
    .filter((n) => n !== null);
  const avgReqAge = jobAges.length > 0 ? +(jobAges.reduce((a, b) => a + b, 0) / jobAges.length).toFixed(1) : 0;

  const appAges = rawApps
    .map((a) => {
      const c = new Date(a.createdAt).getTime();
      const u = new Date(a.updatedAt).getTime();
      return !isNaN(c) && !isNaN(u) ? Math.max(0, (u - c) / (1000 * 60 * 60 * 24)) : null;
    })
    .filter((n) => n !== null);
  const avgStageTurnaround = appAges.length > 0 ? +(appAges.reduce((a, b) => a + b, 0) / appAges.length).toFixed(1) : 0;

  const rawInterviews = interviewsRes?.data?.items || interviewsRes?.items || (Array.isArray(interviewsRes?.data) ? interviewsRes.data : []);
  const interviewsTotal = rawInterviews.length;
  const interviewsWithFeedback = rawInterviews.filter((i) => i.hasFeedback).length;
  const feedbackRate = interviewsTotal > 0 ? Math.round((interviewsWithFeedback / interviewsTotal) * 100) : 0;

  const sla = {
    avg_req_age: avgReqAge,
    avg_stage_turnaround: avgStageTurnaround,
    interviews_total: interviewsTotal,
    interviews_with_feedback: interviewsWithFeedback,
    feedback_rate: feedbackRate,
    metrics: [
      {
        label: "Requisition Active Duration",
        val: `${avgReqAge} days`,
        target: "Under 30 days",
        met: avgReqAge <= 30,
      },
      {
        label: "Candidate Processing Latency",
        val: `${avgStageTurnaround} days`,
        target: "Under 2 days",
        met: avgStageTurnaround <= 2,
      },
      {
        label: "Interview Feedback Completion",
        val: `${feedbackRate}%`,
        target: "Above 50%",
        met: feedbackRate >= 50,
      },
      {
        label: "Pipeline Advancement Rate",
        val: `${positiveRate}%`,
        target: "Above 10%",
        met: positiveRate >= 10,
      },
    ],
  };

  // Forecast strictly derived from live pipeline volume and observed positive conversion rate
  const estHires30d = Math.max(offers, Math.round(inPipeline * (positiveRate / 100)));
  const estHires90d = Math.min(openPositions || inPipeline, Math.max(offers, Math.round(inPipeline * (positiveRate / 100) * 1.5)));
  const coverageRatio = openPositions > 0 ? +(inPipeline / openPositions).toFixed(2) : 0;
  const fulfillmentGap = Math.max(0, openPositions - estHires90d);

  // Tapered funnel stages matching mockup
  // Tapered funnel counted by how far each application actually reached, using
  // the shared catalog. Monotonic by construction (Applied ≥ Screened ≥
  // Interviewed ≥ Offered ≥ Hired); null/unknown statuses are handled safely and
  // never inflate a later stage (the earlier `|| hiredCount > 0` bug is gone).
  const screenedCount = rawApps.filter((a) => isScreened(a.status)).length;
  const interviewedCount = rawApps.filter((a) => isInterviewed(a.status)).length;
  const offeredCount = rawApps.filter((a) => isOffered(a.status)).length;
  const hiredTotal = rawApps.filter((a) => isHired(a.status)).length;

  const tapered_funnel = [
    { stage: "Applied", count: totalCandidates },
    { stage: "Screened", count: screenedCount },
    { stage: "Interviewed", count: interviewedCount },
    { stage: "Offered", count: offeredCount },
    { stage: "Hired", count: hiredTotal },
  ];

  // Employment breakdown
  const empMap = { full_time: 0, contract: 0, internship: 0, freelancer: 0 };
  for (const j of rawJobs) {
    const t = String(j.employmentType || j.job_type || "").toLowerCase();
    if (t.includes("full")) empMap.full_time++;
    else if (t.includes("contract")) empMap.contract++;
    else if (t.includes("intern")) empMap.internship++;
    else if (t.includes("free")) empMap.freelancer++;
    else empMap.full_time++;
  }
  const empTotal = (empMap.full_time + empMap.contract + empMap.internship + empMap.freelancer) || 1;
  const employment_breakdown = [
    { label: "Full-time", count: empMap.full_time, pct: Math.round((empMap.full_time / empTotal) * 100), color: "#818cf8" },
    { label: "Contract", count: empMap.contract, pct: Math.round((empMap.contract / empTotal) * 100), color: "#22d3ee" },
    { label: "Internship", count: empMap.internship, pct: Math.round((empMap.internship / empTotal) * 100), color: "#fbbf24" },
    { label: "Freelancer", count: empMap.freelancer, pct: Math.round((empMap.freelancer / empTotal) * 100), color: "#34d399" },
  ];

  // Time-to-hire derived directly from real database application timestamps for hired candidates
  const hiredApps = rawApps.filter((a) => isHired(a.status));
  const monthlyTurnaround = new Map();
  for (const a of hiredApps) {
    const c = new Date(a.createdAt).getTime();
    const u = new Date(a.updatedAt || a.createdAt).getTime();
    if (!isNaN(c) && !isNaN(u)) {
      const days = Math.max(1, Math.round((u - c) / (1000 * 60 * 60 * 24)));
      const dateObj = new Date(a.updatedAt || a.createdAt);
      const monthKey = dateObj.toLocaleDateString("en-US", { month: "short", year: "numeric" });
      if (!monthlyTurnaround.has(monthKey)) {
        monthlyTurnaround.set(monthKey, { month: monthKey, totalDays: 0, count: 0, time: dateObj.getTime() });
      }
      const m = monthlyTurnaround.get(monthKey);
      m.totalDays += days;
      m.count += 1;
    }
  }
  const time_to_hire_trend = Array.from(monthlyTurnaround.values())
    .sort((a, b) => a.time - b.time)
    .map((m) => ({
      month: m.month,
      days: +(m.totalDays / m.count).toFixed(1),
      count: m.count,
    }));

  const forecast = {
    open_positions: openPositions,
    in_pipeline: inPipeline,
    conversion_rate: positiveRate,
    estimated_hires_30d: estHires30d,
    estimated_hires_90d: estHires90d,
    coverage_ratio: coverageRatio,
    fulfillment_gap: fulfillmentGap,
  };

  return {
    totals: {
      jobs: totalJobs,
      active_jobs: activeJobs,
      open_positions: openPositions,
      candidates: totalCandidates,
      in_pipeline: inPipeline,
      offers,
    },
    conversion: {
      positive,
      negative,
      positive_rate: positiveRate,
      rejection_rate: rejectionRate,
    },
    by_client: by_client.length > 0 ? by_client : [{ label: "No client data", count: 0 }],
    funnel,
    by_status: by_status.length > 0 ? by_status : [{ label: "No status data", count: 0 }],
    by_recruiter: by_recruiter.length > 0 ? by_recruiter : [{ label: "Unassigned", count: 0 }],
    recruiter_benchmarks,
    sources: sources.length > 0 ? sources : [{ label: "Direct Sourced", count: 0, note: "0%", conversion_rate: "0%" }],
    sla,
    forecast,
    tapered_funnel,
    employment_breakdown,
    time_to_hire_trend,
    hired_total: hiredTotal,
  };
}
