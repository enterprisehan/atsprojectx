import React, { useState } from "react";
import {
  Briefcase,
  CheckCircle2,
  Users,
  GitPullRequest,
  Award,
  TrendingUp,
  TrendingDown,
  Clock,
  Sparkles,
  Search,
  ChevronRight,
  TrendingUp as TrendUpIcon,
  Calendar,
  MoreVertical,
  ChevronDown,
  RefreshCw
} from "lucide-react";
import { loadAnalyticsOverview } from "../lib/analyticsOverview.js";
import { useAsync } from "../hooks/useAsync.js";
import { MetricSkeleton, CardSkeleton } from "../components/ui/Skeletons.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";
import BarChart from "../components/ui/BarChart.jsx";

const colorMap = {
  indigo: "bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border-indigo-500/20",
  green: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
  cyan: "bg-cyan-500/10 text-cyan-600 dark:text-cyan-400 border-cyan-500/20",
  violet: "bg-violet-500/10 text-violet-600 dark:text-violet-400 border-violet-500/20",
  blue: "bg-blue-500/10 text-blue-600 dark:text-blue-400 border-blue-500/20",
  red: "bg-red-500/10 text-red-600 dark:text-red-400 border-red-500/20",
};

const bgGlowMap = {
  indigo: "bg-indigo-500",
  green: "bg-emerald-500",
  cyan: "bg-cyan-500",
  violet: "bg-violet-500",
  blue: "bg-blue-500",
  red: "bg-red-500",
};

function renderSubtext(sub) {
  if (!sub) return null;
  const trendMatch = sub.match(/^([+-]\d+(?:\.\d+)?%?)/);
  if (trendMatch) {
    const trendVal = trendMatch[1];
    const rest = sub.replace(trendVal, "").trim();
    const isPositive = trendVal.startsWith("+") && !sub.includes("Rejection");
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

export default function Analytics() {
  const [dateRange, setDateRange] = useState("all");
  const { data, loading, error, refresh } = useAsync(() => loadAnalyticsOverview(dateRange), [dateRange]);
  const [activeTab, setActiveTab] = useState("overview");

  if (loading) {
    return (
      <div className="space-y-6">
        <MetricSkeleton />
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <CardSkeleton />
          <CardSkeleton />
        </div>
      </div>
    );
  }

  if (error) return <ErrorBox err={error} onRetry={refresh} />;

  const t = data.totals || {};
  const sourcingChannels = data.sources || [];
  const topSource = sourcingChannels[0];
  const slaMetrics = data.sla?.metrics || [];
  const recruiterBenchmarks = data.recruiter_benchmarks || [];
  const forecast = data.forecast || {};
  // Only data actually derived by loadAnalyticsOverview() is shown — no invented
  // fallback stages, employment mixes or trend points. Missing → empty state.
  const funnelStages = Array.isArray(data.tapered_funnel) ? data.tapered_funnel : [];
  const empBreakdown = Array.isArray(data.employment_breakdown) ? data.employment_breakdown : [];
  const empTotal = empBreakdown.reduce((sum, item) => sum + (Number(item.count) || 0), 0);
  const timeToHireTrend = Array.isArray(data.time_to_hire_trend) ? data.time_to_hire_trend : [];
  const recruiterCounts = recruiterBenchmarks.map((x) => Number(x.submissions || x.count) || 0);
  const recruiterMax = Math.max(1, ...recruiterCounts);

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-4 bg-surface p-5 border border-border rounded-2xl shadow-xs">
        <div>
          <h1 className="text-xl font-bold text-text flex items-center gap-2">
            <div className="w-8 h-8 rounded-xl bg-primary/10 border border-primary/20 flex items-center justify-center text-primary">
              <Sparkles className="w-4 h-4" />
            </div>
            <span>Recruitment Analytics &amp; Insights</span>
          </h1>
          <p className="text-xs text-text-muted mt-1">
            Recruitment metrics, conversion rates, and sourcing funnels.
          </p>
        </div>

        <div className="flex items-center gap-2.5">
          <div className="relative">
            <select
              value={dateRange}
              onChange={(e) => setDateRange(e.target.value)}
              className="appearance-none text-xs font-bold pl-3 pr-8 py-2 rounded-xl bg-surface-2 border border-border text-text hover:border-border-strong focus:outline-none focus:ring-1.5 focus:ring-primary shadow-2xs transition-all cursor-pointer"
            >
              <option value="all">All Time</option>
              <option value="30d">Last 30 Days</option>
              <option value="3m">Last 3 Months</option>
              <option value="6m">Last 6 Months</option>
              <option value="1y">This Year</option>
            </select>
            <ChevronDown className="w-3.5 h-3.5 absolute right-2.5 top-1/2 -translate-y-1/2 text-text-faint pointer-events-none" />
          </div>

          <button
            type="button"
            onClick={refresh}
            className="w-8 h-8 rounded-xl border border-border bg-surface-2 text-text-muted hover:text-text hover:border-border-strong flex items-center justify-center transition-colors cursor-pointer"
            title="Refresh Analytics"
            aria-label="Refresh Analytics"
          >
            <RefreshCw className="w-3.5 h-3.5" />
          </button>
        </div>
      </div>

      {/* Primary Tabs */}
      <div className="flex bg-surface-2 p-1 border border-border rounded-xl flex-none overflow-x-auto gap-1.5 w-max">
        {["overview", "pipeline", "recruiters", "sources", "sla", "forecast"].map((tab) => (
          <button
            key={tab}
            onClick={() => setActiveTab(tab)}
            className={`px-4 py-2 rounded-lg text-xs font-extrabold capitalize tracking-normal transition-all duration-150 cursor-pointer ${
              activeTab === tab
                ? "bg-surface text-primary shadow-sm"
                : "text-text-muted hover:text-text hover:bg-surface-2/50"
            }`}
          >
            {tab.replace("_", " ")}
          </button>
        ))}
      </div>

      {/* Tab content */}
      <div className="space-y-6">
        {activeTab === "overview" && (
          <>
            {/* Mockup Screen 9 Executive Metric Tiles */}
            <div className="grid grid-cols-2 md:grid-cols-4 lg:grid-cols-4 gap-4">
              <MetricTile icon={Briefcase} label="Total Jobs" value={t.jobs} sub="All requisitions" color="indigo" />
              <MetricTile icon={CheckCircle2} label="Active Jobs" value={t.active_jobs} sub="Open reqs" color="green" />
              <MetricTile icon={Users} label="Open Positions" value={t.open_positions} sub="Headcount" color="cyan" />
              <MetricTile icon={Users} label="Candidates" value={t.candidates} sub="Applications on record" color="violet" />
              <MetricTile icon={GitPullRequest} label="In Pipeline" value={t.in_pipeline} sub="Active progression" color="blue" />
              <MetricTile icon={Award} label="Offers / Selected" value={t.offers} sub="Offers & selections" color="green" />
              <MetricTile icon={TrendingUp} label="Positive Rate" value={data.conversion.positive_rate + "%"} sub="Selected / offered" color="green" />
              <MetricTile icon={TrendingDown} label="Rejection Rate" value={data.conversion.rejection_rate + "%"} sub="Rejected / declined" color="red" />
            </div>

            {/* 2x2 Grid Matching Mockup Screen 9 */}
            <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
              {/* Hiring Funnel Card */}
              <ChartCard title="Hiring Funnel" sub="Application flow and conversion through hiring stages">
                <div className="pt-2">
                  <div className="flex flex-col gap-2" data-testid="hiring-funnel">
                    {funnelStages.length === 0 && (
                      <p className="text-xs text-text-faint">Funnel data is not available.</p>
                    )}
                    {funnelStages.map((stage, idx) => {
                      const total = funnelStages[0]?.count || 0;
                      // Real share of the first stage; the bar keeps a minimum visual
                      // width only so its label stays legible — the label is never clamped.
                      const pct = total > 0 ? Math.round((stage.count / total) * 100) : 0;
                      const barWidth = Math.max(8, Math.min(100, pct));
                      const colors = [
                        "from-indigo-500 to-indigo-600",
                        "from-indigo-600 to-blue-500",
                        "from-blue-500 to-cyan-500",
                        "from-cyan-500 to-teal-500",
                        "from-emerald-500 to-emerald-600",
                      ];
                      return (
                        <div key={stage.stage} className="flex items-center justify-between gap-4">
                          <div className="w-24 text-xs font-bold text-text-muted">{stage.stage}</div>
                          <div className="flex-1 flex justify-center">
                            <div
                              className={`h-8 rounded-lg bg-gradient-to-r ${colors[idx % colors.length]} flex items-center justify-center text-white text-xs font-bold shadow-xs transition-all duration-300`}
                              style={{ width: `${barWidth}%` }}
                            >
                              {pct}%
                            </div>
                          </div>
                          <div className="w-16 text-right text-xs font-black text-text">
                            {stage.count}
                          </div>
                        </div>
                      );
                    })}
                  </div>
                </div>
              </ChartCard>

              {/* Hiring by Employment Type (Donut) */}
              <ChartCard title="Hiring by Employment Type" sub="Distribution of roles across employment models">
                <div className="flex flex-col sm:flex-row items-center justify-center gap-6 pt-2">
                  {/* SVG Donut */}
                  <div className="relative w-36 h-36 flex items-center justify-center shrink-0">
                    <svg className="w-full h-full -rotate-90" viewBox="0 0 100 100">
                      <circle cx="50" cy="50" r="38" fill="none" stroke="currentColor" strokeWidth="12" className="text-surface-2" />
                      {(() => {
                        let accumulatedOffset = 0;
                        const circumference = 2 * Math.PI * 38;
                        // Arcs come from the real job counts; a zero total draws no arcs.
                        if (empTotal === 0) return null;
                        return empBreakdown.filter((item) => Number(item.count) > 0).map((item, i) => {
                          const strokeDash = (Number(item.count) / empTotal) * circumference;
                          const offset = accumulatedOffset;
                          accumulatedOffset += strokeDash;
                          return (
                            <circle
                              key={i}
                              data-testid="employment-arc"
                              data-label={item.label}
                              cx="50"
                              cy="50"
                              r="38"
                              fill="none"
                              stroke={item.color}
                              strokeWidth="12"
                              strokeDasharray={`${strokeDash} ${circumference - strokeDash}`}
                              strokeDashoffset={-offset}
                              className="transition-all duration-500"
                            />
                          );
                        });
                      })()}
                    </svg>
                    <div className="absolute inset-0 flex flex-col items-center justify-center text-center">
                      <span className="text-xl font-black text-text leading-tight" data-testid="analytics-hired-total">{data.hired_total ?? "—"}</span>
                      <span className="text-[10px] font-bold text-text-faint uppercase tracking-wider">Hired</span>
                    </div>
                  </div>

                  {/* Legend */}
                  <div className="space-y-2.5 w-full sm:w-auto">
                    {empBreakdown.length === 0 && (
                      <p className="text-xs text-text-faint">Employment-type data is not available.</p>
                    )}
                    {empBreakdown.map((item, i) => (
                      <div key={i} className="flex items-center justify-between sm:justify-start gap-3 text-xs">
                        <div className="flex items-center gap-2">
                          <span className="w-2.5 h-2.5 rounded-full" style={{ backgroundColor: item.color }} />
                          <span className="text-text-muted font-medium">{item.label}</span>
                        </div>
                        <span className="font-black text-text">{item.pct}%</span>
                      </div>
                    ))}
                  </div>
                </div>
              </ChartCard>

              {/* Recruiter Performance */}
              <ChartCard title="Recruiter Performance" sub="Top recruiter candidate completions and progression">
                <div className="space-y-3.5 pt-2" data-testid="recruiter-performance">
                  {recruiterBenchmarks.length === 0 && (
                    <p className="text-xs text-text-faint">No recruiter activity recorded yet.</p>
                  )}
                  {recruiterBenchmarks.slice(0, 4).map((r, i) => {
                    const count = Number(r.submissions || r.count) || 0;
                    const pct = Math.round((count / recruiterMax) * 100);
                    return (
                      <div key={i} className="space-y-1" data-testid="recruiter-performance-row">
                        <div className="flex items-center justify-between text-xs">
                          <span className="font-semibold text-text">{r.recruiter || r.label}</span>
                          <span className="font-black text-text">{count}</span>
                        </div>
                        <div className="h-2.5 rounded-full bg-surface-2 overflow-hidden border border-border/40">
                          <div
                            className="h-full rounded-full bg-gradient-to-r from-primary via-indigo-500 to-violet-500 transition-all duration-300"
                            style={{ width: `${count > 0 ? Math.max(8, pct) : 0}%` }}
                          />
                        </div>
                      </div>
                    );
                  })}
                </div>
              </ChartCard>

              {/* Time to Hire Trend (Days) */}
              <ChartCard title="Time to Hire Trend (Days)" sub="Average turnaround duration over historical months">
                <div className="pt-2 flex flex-col justify-between h-44" data-testid="time-to-hire">
                  {timeToHireTrend.length === 0 ? (
                    <div className="flex-1 flex items-center justify-center text-center px-4">
                      <p className="text-xs text-text-faint">
                        Time-to-hire data is not available yet. It requires hire dates that the current
                        job and application records do not provide.
                      </p>
                    </div>
                  ) : (
                    <>
                      <div className="flex-1 relative flex items-center justify-center">
                        {(() => {
                          // Plot only real points supplied by the loader.
                          const days = timeToHireTrend.map((p) => Number(p.days) || 0);
                          const min = Math.min(...days);
                          const range = Math.max(...days) - min || 1;
                          const step = timeToHireTrend.length > 1 ? 280 / (timeToHireTrend.length - 1) : 0;
                          const pts = days.map((d, i) => [10 + i * step, 70 - ((d - min) / range) * 60]);
                          return (
                            <svg className="w-full h-28 overflow-visible" viewBox="0 0 300 80" preserveAspectRatio="none">
                              <polyline
                                points={pts.map((p) => p.join(",")).join(" ")}
                                fill="none"
                                stroke="#818cf8"
                                strokeWidth="3"
                                strokeLinecap="round"
                              />
                              {pts.map(([x, y], i) => (
                                <circle key={i} cx={x} cy={y} r="4" fill="#818cf8" className="stroke-surface stroke-2" />
                              ))}
                            </svg>
                          );
                        })()}
                      </div>
                      <div className="flex justify-between text-[11px] font-bold text-text-faint px-2 pt-2 border-t border-border">
                        {timeToHireTrend.map((p, idx) => (
                          <span key={idx}>{p.month} ({p.days}d)</span>
                        ))}
                      </div>
                    </>
                  )}
                </div>
              </ChartCard>
            </div>

            {/* Additional Overview Cards: Client Distribution & Conversion */}
            <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
              <ChartCard title="Candidates by Client" sub="Distribution of candidates across client accounts.">
                <BarChart items={data.by_client} />
              </ChartCard>
              <ChartCard title="General Conversion" sub="Status conversion summary.">
                <div className="p-4 bg-surface-2 rounded-xl border border-border space-y-4">
                  <div className="flex justify-between items-center text-xs">
                    <span className="text-text-muted">Total Submissions Checked</span>
                    <strong className="text-text font-bold">{t.candidates}</strong>
                  </div>
                  <div className="flex justify-between items-center text-xs">
                    <span className="text-text-muted">Cleared Stages / Positive</span>
                    <strong className="text-emerald-600 font-bold">{data.conversion.positive}</strong>
                  </div>
                  <div className="flex justify-between items-center text-xs">
                    <span className="text-text-muted">Dropped / Rejected</span>
                    <strong className="text-red-500 font-bold">{data.conversion.negative}</strong>
                  </div>
                  <div className="flex justify-between items-center text-xs">
                    <span className="text-text-muted">Active In Pipeline</span>
                    <strong className="text-blue-500 font-bold">{t.in_pipeline}</strong>
                  </div>
                </div>
              </ChartCard>
            </div>
          </>
        )}

        {activeTab === "pipeline" && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            <ChartCard title="Pipeline Funnel" sub="Candidate volumes at screening, review, interview, and selection.">
              <BarChart items={data.funnel.map((f) => {
                const total = t.candidates || 1;
                const pct = Math.round((f.count / total) * 100);
                return { label: f.stage, count: f.count, note: `${pct}%` };
              })} />
            </ChartCard>
            <ChartCard title="Candidates by Status" sub="Total count of candidate statuses in the system.">
              <BarChart items={data.by_status} />
            </ChartCard>
          </div>
        )}

        {activeTab === "recruiters" && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            <ChartCard title="Candidates by Recruiter" sub="Workload and submission volumes by recruiter.">
              <BarChart items={data.by_recruiter} />
            </ChartCard>
            <ChartCard title="Recruiter Performance Benchmarks" sub="Live candidate submittals and stage progression.">
              <div className="overflow-x-auto">
                <table className="w-full text-xs text-left">
                  <thead>
                    <tr className="border-b border-border text-text-faint font-semibold">
                      <th className="pb-2">Recruiter</th>
                      <th className="pb-2 text-center">Submissions</th>
                      <th className="pb-2 text-center">Cleared</th>
                      <th className="pb-2 text-center">Offers</th>
                      <th className="pb-2 text-right">Conversion</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-border/60">
                    {recruiterBenchmarks.map((r, idx) => (
                      <tr key={idx} className="hover:bg-surface-2/40 transition-colors">
                        <td className="py-2.5 font-bold text-text flex items-center gap-2">
                          <span className={`w-5 h-5 rounded-md flex items-center justify-center text-[10px] font-black shrink-0 ${
                            idx === 0 ? "bg-amber-500/15 text-amber-600 dark:text-amber-400 border border-amber-500/30" : "bg-surface-2 text-text-faint border border-border"
                          }`}>
                            #{idx + 1}
                          </span>
                          <span className="truncate">{r.recruiter}</span>
                        </td>
                        <td className="py-2.5 text-center text-text font-semibold">{r.submissions}</td>
                        <td className="py-2.5 text-center text-emerald-600 font-bold">{r.positive}</td>
                        <td className="py-2.5 text-center text-primary font-bold">{r.offers}</td>
                        <td className="py-2.5 text-right font-black text-text">
                          <span className={`px-2 py-0.5 rounded-md text-[11px] font-bold ${
                            r.conversion_rate > 0 ? "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border border-emerald-500/20" : "bg-surface-2 text-text-faint"
                          }`}>
                            {r.conversion_rate}%
                          </span>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </ChartCard>
          </div>
        )}

        {activeTab === "sources" && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            <ChartCard title="Sourcing Channels" sub="Candidate pipeline breakdown by actual application source.">
              <BarChart items={sourcingChannels} />
            </ChartCard>
            <ChartCard title="Channel Efficiency Insights" sub="Dynamic source performance based on candidate progression.">
              <div className="space-y-3">
                {sourcingChannels.map((src, idx) => (
                  <div key={idx} className="p-3 bg-surface-2 border border-border rounded-xl flex items-center justify-between">
                    <div>
                      <h4 className="text-xs font-bold text-text">{src.label}</h4>
                      <p className="text-[10px] text-text-faint mt-0.5">
                        {src.count} candidate{src.count !== 1 ? "s" : ""} ({src.note} of pool)
                      </p>
                    </div>
                    <div className="text-right">
                      <span className="text-xs font-black text-emerald-600">
                        {src.conversion_rate} conversion
                      </span>
                      <span className="block text-[10px] text-text-faint font-semibold mt-0.5">
                        {src.offers} offer{src.offers !== 1 ? "s" : ""} • {src.positive} cleared
                      </span>
                    </div>
                  </div>
                ))}
                {topSource && (
                  <p className="text-xs text-text-muted mt-2 pt-2 border-t border-border">
                    💡 <strong className="text-text">{topSource.label}</strong> is the primary source, accounting for {topSource.note} of all candidates evaluated.
                  </p>
                )}
              </div>
            </ChartCard>
          </div>
        )}

        {activeTab === "sla" && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            <ChartCard title="SLA Timeframes" sub="Actual pipeline progression turnaround compared to targets.">
              <div className="space-y-3">
                {slaMetrics.map((sla, idx) => (
                  <div key={idx} className="p-3 bg-surface-2 border border-border rounded-xl flex items-center justify-between">
                    <div>
                      <h4 className="text-xs font-bold text-text">{sla.label}</h4>
                      <p className="text-[10px] text-text-faint mt-0.5">Target: {sla.target}</p>
                    </div>
                    <div className="text-right">
                      <span className={`text-sm font-black ${sla.met ? "text-emerald-600" : "text-amber-500"}`}>
                        {sla.val}
                      </span>
                      <span className={`block text-[9px] font-bold uppercase mt-0.5 ${sla.met ? "text-emerald-600/80" : "text-amber-500/80"}`}>
                        {sla.met ? "SLA MET" : "ATTENTION"}
                      </span>
                    </div>
                  </div>
                ))}
              </div>
            </ChartCard>
            <ChartCard title="SLA Progression Notes" sub="Dynamic pipeline turnaround metrics.">
              <div className="p-4 bg-surface-2 rounded-xl border border-border space-y-3 text-xs text-text-muted leading-relaxed">
                <div className="flex justify-between items-center pb-2 border-b border-border/60">
                  <span>Active Requisitions Average Age</span>
                  <strong className="text-text font-bold">{data.sla?.avg_req_age ?? 0} days</strong>
                </div>
                <div className="flex justify-between items-center pb-2 border-b border-border/60">
                  <span>Candidate Stage Processing Turnaround</span>
                  <strong className="text-text font-bold">{data.sla?.avg_stage_turnaround ?? 0} days</strong>
                </div>
                <div className="flex justify-between items-center pb-2 border-b border-border/60">
                  <span>Interviews with Completed Feedback</span>
                  <strong className="text-emerald-600 font-bold">
                    {data.sla?.interviews_with_feedback ?? 0} / {data.sla?.interviews_total ?? 0} ({data.sla?.feedback_rate ?? 0}%)
                  </strong>
                </div>
                <p className="text-[11px] text-text-faint pt-1">
                  Turnaround times and SLAs are calculated dynamically from creation and evaluation timestamps across jobs, applications, and scheduled interview rounds.
                </p>
              </div>
            </ChartCard>
          </div>
        )}

        {activeTab === "forecast" && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
            <ChartCard title="Hiring Forecast Model" sub="Dynamic hiring projections based on active pipeline velocity.">
              <div className="p-4 bg-surface-2 rounded-xl border border-border space-y-4">
                <div className="flex justify-between items-center text-xs">
                  <span className="text-text-muted">Active Requirements Openings</span>
                  <strong className="text-text font-bold">{forecast.open_positions ?? t.open_positions}</strong>
                </div>
                <div className="flex justify-between items-center text-xs">
                  <span className="text-text-muted">Candidates in Active Pipeline</span>
                  <strong className="text-text font-bold">{forecast.in_pipeline ?? t.in_pipeline}</strong>
                </div>
                <div className="flex justify-between items-center text-xs">
                  <span className="text-text-muted">Observed Stage Conversion Rate</span>
                  <strong className="text-emerald-600 font-bold">{forecast.conversion_rate ?? data.conversion.positive_rate}%</strong>
                </div>
                <div className="flex justify-between items-center text-xs">
                  <span className="text-text-muted">Pipeline Coverage Ratio</span>
                  <strong className="text-primary font-bold">{forecast.coverage_ratio ?? 0}x</strong>
                </div>
                <div className="flex justify-between items-center text-xs pt-2 border-t border-border">
                  <span className="text-text-muted">Estimated Hires Next 30 Days</span>
                  <strong className="text-indigo-600 font-bold">{forecast.estimated_hires_30d ?? 0}</strong>
                </div>
                <div className="flex justify-between items-center text-xs">
                  <span className="text-text-muted">Estimated Hires Next 90 Days</span>
                  <strong className="text-indigo-600 font-bold">{forecast.estimated_hires_90d ?? 0}</strong>
                </div>
              </div>
            </ChartCard>
            <ChartCard title="Predictive Analysis Rules" sub="Recruitment velocity forecast.">
              <div className="p-4 bg-surface-2 rounded-xl border border-border text-xs text-text-muted leading-relaxed space-y-3">
                <p>
                  Current pipeline contains <strong className="text-text">{forecast.in_pipeline ?? 0} candidates</strong> across <strong className="text-text">{forecast.open_positions ?? 0} open positions</strong> (coverage: <strong className="text-text">{forecast.coverage_ratio ?? 0}x</strong>).
                </p>
                <p>
                  Based on the observed positive progression rate of <strong className="text-text">{forecast.conversion_rate ?? 0}%</strong>, expected quarter fulfillment is <strong className="text-text">{forecast.estimated_hires_90d ?? 0} hires</strong>.
                </p>
                <p className="text-[11px] text-text-faint pt-2 border-t border-border">
                  Forecast projections are dynamically derived from real-time application progression status and current requisition headcounts.
                </p>
              </div>
            </ChartCard>
          </div>
        )}
      </div>
    </div>
  );
}

function ChartCard({ title, sub, children }) {
  return (
    <div className="p-6 rounded-2xl border border-border bg-surface shadow-xs flex flex-col justify-between space-y-4 hover:border-border-strong transition-all duration-200">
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
