import React, { useState, useMemo } from "react";
import {
  Briefcase,
  UserPlus,
  Send,
  Eye,
  CheckCircle2,
  Calendar,
  Clock,
  MessageSquare,
  FileText,
  Link2,
  XCircle,
  HelpCircle,
  ExternalLink,
  ChevronRight,
  Filter,
  Check,
  Search,
  Sparkles,
} from "lucide-react";
import { fmtDateTimeIST } from "../../lib/format.js";
import { StatusBadge } from "../ats/StatusBadge.jsx";
import { Button } from "../ui/Button.jsx";

// 12 canonical lifecycle stages with rich distinct colors & accents
export const LIFECYCLE_STAGES = [
  {
    step: 1,
    id: "JOB_CREATED",
    name: "Job Created",
    service: "job-service",
    icon: Briefcase,
    colorStyle: {
      bg: "bg-blue-500/10 text-blue-600 dark:text-blue-400 border-blue-500/20",
      borderActive: "border-blue-500/50 hover:border-blue-500",
      accent: "text-blue-600 dark:text-blue-400",
      badge: "bg-blue-500/15 text-blue-700 dark:text-blue-300",
    },
    description: "Requisition created with title, department, requirements, and hiring team.",
    matchActions: ["JOB_CREATED"],
  },
  {
    step: 2,
    id: "JOB_PUBLISHED",
    name: "Job Published",
    service: "job-service",
    icon: Briefcase,
    colorStyle: {
      bg: "bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border-indigo-500/20",
      borderActive: "border-indigo-500/50 hover:border-indigo-500",
      accent: "text-indigo-600 dark:text-indigo-400",
      badge: "bg-indigo-500/15 text-indigo-700 dark:text-indigo-300",
    },
    description: "Job opened and published to external portals and internal candidate pools.",
    matchActions: ["JOB_PUBLISHED", "JOB_OPENED", "JOB_STATUS_UPDATED"],
  },
  {
    step: 3,
    id: "CANDIDATE_CREATED",
    name: "Candidate Created",
    service: "candidate-service",
    icon: UserPlus,
    colorStyle: {
      bg: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
      borderActive: "border-emerald-500/50 hover:border-emerald-500",
      accent: "text-emerald-600 dark:text-emerald-400",
      badge: "bg-emerald-500/15 text-emerald-700 dark:text-emerald-300",
    },
    description: "Candidate profile registered with contact details, resume, and skills.",
    matchActions: ["CANDIDATE_CREATED"],
  },
  {
    step: 4,
    id: "APPLICATION_SUBMITTED",
    name: "Application Submitted",
    service: "application-service",
    icon: Send,
    colorStyle: {
      bg: "bg-teal-500/10 text-teal-600 dark:text-teal-400 border-teal-500/20",
      borderActive: "border-teal-500/50 hover:border-teal-500",
      accent: "text-teal-600 dark:text-teal-400",
      badge: "bg-teal-500/15 text-teal-700 dark:text-teal-300",
    },
    description: "Application linked between candidate and job requisition.",
    matchActions: ["APPLICATION_SUBMITTED", "ApplicationCreated"],
  },
  {
    step: 5,
    id: "APPLICATION_REVIEWED",
    name: "Application Reviewed",
    service: "application-service",
    icon: Eye,
    colorStyle: {
      bg: "bg-cyan-500/10 text-cyan-600 dark:text-cyan-400 border-cyan-500/20",
      borderActive: "border-cyan-500/50 hover:border-cyan-500",
      accent: "text-cyan-600 dark:text-cyan-400",
      badge: "bg-cyan-500/15 text-cyan-700 dark:text-cyan-300",
    },
    description: "Recruiter or Hiring Manager reviewed candidate qualifications and resume.",
    matchActions: ["APPLICATION_REVIEWED", "APPLICATION_HM_REVIEWED"],
  },
  {
    step: 6,
    id: "APPLICATION_SHORTLISTED",
    name: "Application Shortlisted / Rejected",
    service: "application-service",
    icon: CheckCircle2,
    colorStyle: {
      bg: "bg-violet-500/10 text-violet-600 dark:text-violet-400 border-violet-500/20",
      borderActive: "border-violet-500/50 hover:border-violet-500",
      accent: "text-violet-600 dark:text-violet-400",
      badge: "bg-violet-500/15 text-violet-700 dark:text-violet-300",
    },
    description: "Candidate advanced to interview pipeline or rejected at resume screening.",
    matchActions: [
      "APPLICATION_SHORTLISTED",
      "APPLICATION_REJECTED",
      "APPLICATION_SCREEN_SELECTED",
      "APPLICATION_SCREEN_REJECTED",
      "APPLICATION_SELECTION_CONFIRM",
    ],
  },
  {
    step: 7,
    id: "INTERVIEW_SCHEDULED",
    name: "Interview Scheduled",
    service: "interview-service",
    icon: Calendar,
    colorStyle: {
      bg: "bg-amber-500/10 text-amber-600 dark:text-amber-400 border-amber-500/20",
      borderActive: "border-amber-500/50 hover:border-amber-500",
      accent: "text-amber-600 dark:text-amber-400",
      badge: "bg-amber-500/15 text-amber-700 dark:text-amber-300",
    },
    description: "Round scheduled with interviewers, meeting link, and candidate invitation.",
    matchActions: ["INTERVIEW_SCHEDULED"],
  },
  {
    step: 8,
    id: "INTERVIEW_RESCHEDULED",
    name: "Interview Rescheduled / Cancelled",
    service: "interview-service",
    icon: Clock,
    colorStyle: {
      bg: "bg-orange-500/10 text-orange-600 dark:text-orange-400 border-orange-500/20",
      borderActive: "border-orange-500/50 hover:border-orange-500",
      accent: "text-orange-600 dark:text-orange-400",
      badge: "bg-orange-500/15 text-orange-700 dark:text-orange-300",
    },
    description: "Timing adjustment or cancellation of scheduled interview round.",
    matchActions: ["INTERVIEW_RESCHEDULED", "INTERVIEW_CANCELLED"],
  },
  {
    step: 9,
    id: "INTERVIEW_FEEDBACK_SUBMITTED",
    name: "Interview Feedback Submitted",
    service: "interview-service",
    icon: MessageSquare,
    colorStyle: {
      bg: "bg-purple-500/10 text-purple-600 dark:text-purple-400 border-purple-500/20",
      borderActive: "border-purple-500/50 hover:border-purple-500",
      accent: "text-purple-600 dark:text-purple-400",
      badge: "bg-purple-500/15 text-purple-700 dark:text-purple-300",
    },
    description: "Interviewer submitted scorecard with technical and behavioral evaluation.",
    matchActions: ["INTERVIEW_FEEDBACK_SUBMITTED"],
  },
  {
    step: 10,
    id: "OFFER_CREATED",
    name: "Offer Created",
    service: "offer-service",
    icon: FileText,
    colorStyle: {
      bg: "bg-sky-500/10 text-sky-600 dark:text-sky-400 border-sky-500/20",
      borderActive: "border-sky-500/50 hover:border-sky-500",
      accent: "text-sky-600 dark:text-sky-400",
      badge: "bg-sky-500/15 text-sky-700 dark:text-sky-300",
    },
    description: "Offer compensation details, start date, and terms drafted.",
    matchActions: ["OFFER_CREATED"],
  },
  {
    step: 11,
    id: "OFFER_LINK_ISSUED",
    name: "Offer Link Issued",
    service: "offer-service",
    icon: Link2,
    colorStyle: {
      bg: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
      borderActive: "border-emerald-500/50 hover:border-emerald-500",
      accent: "text-emerald-600 dark:text-emerald-400",
      badge: "bg-emerald-500/15 text-emerald-700 dark:text-emerald-300",
    },
    description: "Secure one-time candidate review link generated and sent for acceptance.",
    matchActions: ["OFFER_LINK_ISSUED"],
  },
  {
    step: 12,
    id: "OFFER_WITHDRAWN",
    name: "Offer Withdrawn / Finalized",
    service: "offer-service",
    icon: XCircle,
    colorStyle: {
      bg: "bg-rose-500/10 text-rose-600 dark:text-rose-400 border-rose-500/20",
      borderActive: "border-rose-500/50 hover:border-rose-500",
      accent: "text-rose-600 dark:text-rose-400",
      badge: "bg-rose-500/15 text-rose-700 dark:text-rose-300",
    },
    description: "Offer accepted, declined by candidate, or officially withdrawn by employer.",
    matchActions: ["OFFER_WITHDRAWN", "OFFER_ACCEPTED", "OFFER_DECLINED"],
  },
];

export function ApplicationFlowView({ events = [], onSelectEvent }) {
  const [selectedGroupKey, setSelectedGroupKey] = useState("all");

  // Group events by correlation or entity to display candidate/application lifecycles
  const flowGroups = useMemo(() => {
    const groups = new Map();

    events.forEach((ev) => {
      const groupKey =
        ev.correlation_id?.startsWith("corr-flow-")
          ? "Demo Hiring Journey (Jan 2026)"
          : ev.entity_id
          ? `${ev.entity_type ? ev.entity_type.toUpperCase() : "ENTITY"}: ${ev.entity_id}`
          : "General Platform Activity";

      if (!groups.has(groupKey)) {
        groups.set(groupKey, []);
      }
      groups.get(groupKey).push(ev);
    });

    return Array.from(groups.entries()).map(([key, groupEvents]) => {
      const sorted = [...groupEvents].sort(
        (a, b) => new Date(a.occurred_at || a.created_at || 0) - new Date(b.occurred_at || b.created_at || 0)
      );

      const completedStageMap = new Map();
      sorted.forEach((e) => {
        const action = e.action?.toUpperCase();
        const stage = LIFECYCLE_STAGES.find((s) => s.matchActions.includes(action));
        if (stage) {
          if (!completedStageMap.has(stage.step)) {
            completedStageMap.set(stage.step, e);
          }
        }
      });

      return {
        key,
        events: sorted,
        completedStageMap,
        totalEvents: sorted.length,
        completedStagesCount: completedStageMap.size,
      };
    });
  }, [events]);

  const activeGroup = useMemo(() => {
    if (selectedGroupKey === "all" || !flowGroups.find((g) => g.key === selectedGroupKey)) {
      return flowGroups[0] || null;
    }
    return flowGroups.find((g) => g.key === selectedGroupKey);
  }, [flowGroups, selectedGroupKey]);

  return (
    <div className="space-y-6">
      {/* Header Info & Group Selector */}
      <div className="bg-surface border border-border rounded-2xl p-5 shadow-xs">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-4">
          <div>
            <h2 className="text-sm font-bold text-text flex items-center gap-2">
              <span className="w-2.5 h-2.5 rounded-full bg-emerald-500 animate-pulse"></span>
              Talent Hiring Lifecycle Flow
            </h2>
            <p className="text-xs text-text-muted mt-1">
              Visualizes the end-to-end recruitment journey from requisition creation through candidate application, interview loops, to offer issuance.
            </p>
          </div>

          {flowGroups.length > 1 && (
            <div className="flex items-center gap-2 self-start md:self-auto">
              <span className="text-xs font-semibold text-text-muted">Workflow Group:</span>
              <select
                value={selectedGroupKey}
                onChange={(e) => setSelectedGroupKey(e.target.value)}
                className="text-xs px-3 py-1.5 rounded-lg border border-border bg-surface text-text font-medium focus:outline-none focus:ring-2 focus:ring-primary/20 cursor-pointer"
              >
                {flowGroups.map((grp) => (
                  <option key={grp.key} value={grp.key}>
                    {grp.key} ({grp.completedStagesCount}/12 stages complete)
                  </option>
                ))}
              </select>
            </div>
          )}
        </div>
      </div>

      {/* Lifecycle Flow Pipeline Grid */}
      <div className="bg-surface border border-border rounded-2xl p-6 shadow-xs space-y-6">
        <div className="flex items-center justify-between border-b border-border/80 pb-3.5">
          <div className="flex items-center gap-2.5">
            <h3 className="text-xs font-black text-text uppercase tracking-wider">
              Hiring Pipeline Progress
            </h3>
            {activeGroup && (
              <span className="text-[11px] px-2.5 py-0.5 bg-primary/10 text-primary font-bold rounded-full border border-primary/20">
                {activeGroup.completedStagesCount} of 12 stages recorded
              </span>
            )}
          </div>
          <span className="text-xs text-text-faint">
            Click any recorded stage to inspect audit event payload
          </span>
        </div>

        {/* 12-Stage Visual Stepper */}
        <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 lg:grid-cols-4 gap-4">
          {LIFECYCLE_STAGES.map((stage) => {
            const Icon = stage.icon;
            const eventMatch = activeGroup?.completedStageMap?.get(stage.step);
            const isCompleted = !!eventMatch;
            const colors = stage.colorStyle;

            return (
              <div
                key={stage.id}
                onClick={() => eventMatch && onSelectEvent?.(eventMatch.id || eventMatch.event_id)}
                className={`relative rounded-xl border p-4 transition-all duration-200 text-left flex flex-col justify-between ${
                  isCompleted
                    ? `bg-surface hover:shadow-md ${colors.borderActive} border cursor-pointer group`
                    : "bg-surface-2/40 border-border/60 opacity-60 cursor-default"
                }`}
              >
                <div>
                  <div className="flex items-center justify-between mb-2.5">
                    <span className="text-[10px] font-black tracking-wider text-text-faint uppercase">
                      Stage {stage.step}
                    </span>
                    {isCompleted ? (
                      <span className="inline-flex items-center gap-1 text-[11px] font-bold text-emerald-600 dark:text-emerald-400 bg-emerald-500/10 px-2 py-0.5 rounded-full border border-emerald-500/20">
                        <Check className="w-3 h-3 stroke-[2.5]" /> Completed
                      </span>
                    ) : (
                      <span className="text-[10px] font-medium text-text-faint bg-surface-2 border border-border px-1.5 py-0.5 rounded">
                        Pending
                      </span>
                    )}
                  </div>

                  <div className="flex items-center gap-3 mb-2">
                    <div
                      className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 border transition-transform duration-200 group-hover:scale-105 ${
                        isCompleted
                          ? colors.bg
                          : "bg-surface-2 text-text-faint border-border"
                      }`}
                    >
                      <Icon className="w-4.5 h-4.5" />
                    </div>
                    <div>
                      <h4
                        className={`text-xs font-bold leading-tight ${
                          isCompleted ? "text-text group-hover:text-primary transition-colors" : "text-text-muted"
                        }`}
                      >
                        {stage.name}
                      </h4>
                      <p className="text-[10.5px] font-mono text-text-faint mt-0.5">
                        {stage.service}
                      </p>
                    </div>
                  </div>

                  <p className="text-xs text-text-muted line-clamp-2 mt-1.5 leading-relaxed">
                    {stage.description}
                  </p>
                </div>

                {isCompleted && eventMatch && (
                  <div className="mt-3.5 pt-2.5 border-t border-border/70 flex flex-col gap-1.5 text-xs">
                    <div className="flex items-center justify-between text-text-faint">
                      <span>Action:</span>
                      <span className="font-mono text-text font-semibold text-[11px]">{eventMatch.action}</span>
                    </div>
                    {eventMatch.actor_name && (
                      <div className="flex items-center justify-between text-text-faint">
                        <span>Actor:</span>
                        <span className="text-text font-medium truncate max-w-[130px]">{eventMatch.actor_name}</span>
                      </div>
                    )}
                    <div className="flex items-center justify-between text-text-faint">
                      <span>Occurred:</span>
                      <span className="text-text text-[11px] font-medium">{fmtDateTimeIST(eventMatch.occurred_at || eventMatch.created_at)}</span>
                    </div>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      </div>

      {/* Chronological Event History within Workflow */}
      <div className="bg-surface border border-border rounded-2xl p-6 shadow-xs space-y-4">
        <div className="flex items-center justify-between border-b border-border/80 pb-3">
          <h3 className="text-xs font-black text-text uppercase tracking-wider">
            Chronological Flow History
          </h3>
          <span className="text-xs font-semibold text-text-muted">
            {activeGroup?.events?.length || 0} event{activeGroup?.events?.length === 1 ? "" : "s"} in this flow
          </span>
        </div>

        {activeGroup && activeGroup.events.length > 0 ? (
          <div className="relative pl-6 space-y-6 before:absolute before:left-2 before:top-2 before:bottom-2 before:w-0.5 before:bg-border">
            {activeGroup.events.map((ev, idx) => (
              <div
                key={ev.id || ev.event_id || idx}
                onClick={() => onSelectEvent?.(ev.id || ev.event_id)}
                className="relative cursor-pointer group"
              >
                {/* Timeline node */}
                <div className="absolute -left-[27px] top-1 w-4 h-4 rounded-full bg-surface border-2 border-primary group-hover:scale-125 transition-transform" />

                <div className="p-3.5 bg-surface hover:bg-surface-2 rounded-xl border border-border hover:border-primary/40 transition-all shadow-xs">
                  <div className="flex flex-wrap items-center justify-between gap-2 mb-1.5">
                    <div className="flex items-center gap-2">
                      <span className="font-mono text-xs font-bold text-text group-hover:text-primary transition-colors">
                        {ev.action}
                      </span>
                      <span className="text-[10px] font-semibold px-2 py-0.5 rounded bg-surface-2 border border-border text-text-muted font-mono">
                        {ev.source_service}
                      </span>
                    </div>
                    <span className="text-[11px] text-text-faint font-mono">
                      {fmtDateTimeIST(ev.occurred_at || ev.created_at)}
                    </span>
                  </div>

                  <p className="text-xs text-text-muted">
                    {ev.detail || "No additional detail recorded for this event."}
                  </p>

                  <div className="flex flex-wrap items-center gap-3 mt-2 pt-2 border-t border-border/50 text-[11px] text-text-faint">
                    {ev.actor_name && (
                      <span>
                        Actor: <strong className="text-text font-medium">{ev.actor_name}</strong> ({ev.actor_role || "User"})
                      </span>
                    )}
                    {ev.entity_type && (
                      <span>
                        Target: <strong className="text-text font-medium">{ev.entity_type}</strong> #{ev.entity_id}
                      </span>
                    )}
                    {ev.correlation_id && (
                      <span className="font-mono text-[10px]">
                        Trace: {ev.correlation_id}
                      </span>
                    )}
                  </div>
                </div>
              </div>
            ))}
          </div>
        ) : (
          <div className="text-center py-8 text-xs text-text-faint">
            No events match the selected flow criteria.
          </div>
        )}
      </div>
    </div>
  );
}
