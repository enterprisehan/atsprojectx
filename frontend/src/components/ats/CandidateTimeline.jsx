import React from "react";
import { CheckCircle, Clock, FileText, UserCheck } from "lucide-react";
import { fmtDate, fmtDateTime } from "../../lib/format.js";

export function CandidateTimeline({ events = [] }) {
  if (!events.length) {
    return (
      <div className="text-xs text-text-muted italic py-4 text-center">
        No status transitions recorded yet.
      </div>
    );
  }

  return (
    <div className="relative pl-6 space-y-6 before:absolute before:left-2.5 before:top-2 before:bottom-2 before:w-0.5 before:bg-border">
      {events.map((evt, i) => (
        <div key={i} className="relative flex items-start gap-3">
          <div className="absolute -left-6 top-0.5 w-5 h-5 rounded-full bg-surface border-2 border-indigo-500 flex items-center justify-center text-indigo-500">
            {evt.type === "interview" ? (
              <UserCheck className="w-3 h-3" />
            ) : evt.type === "offer" ? (
              <FileText className="w-3 h-3" />
            ) : (
              <CheckCircle className="w-3 h-3" />
            )}
          </div>
          <div className="flex-1">
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold text-text">{evt.title || evt.status}</span>
              <span className="text-[11px] text-text-faint flex items-center gap-1">
                <Clock className="w-3 h-3" />
                {evt.timestamp ? fmtDateTime(evt.timestamp) : fmtDate(evt.date)}
              </span>
            </div>
            {evt.note && <div className="text-xs text-text-muted mt-1">{evt.note}</div>}
            {evt.actor && <div className="text-[11px] text-indigo-600 dark:text-indigo-400 font-medium mt-0.5">by {evt.actor}</div>}
          </div>
        </div>
      ))}
    </div>
  );
}

export default CandidateTimeline;
