import React from "react";
import { Mail, Phone, Briefcase, Calendar } from "lucide-react";
import { StatusBadge } from "./StatusBadge.jsx";
import { initials, fmtDate } from "../../lib/format.js";

export function ApplicantCard({ candidate, onClick }) {
  if (!candidate) return null;

  return (
    <div
      onClick={onClick}
      className="p-4 rounded-xl border border-border bg-surface hover:border-indigo-500/40 hover:shadow-md transition-all duration-150 cursor-pointer space-y-3"
    >
      <div className="flex items-start justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-full bg-gradient-to-tr from-indigo-600 to-violet-600 text-white font-bold text-xs flex items-center justify-center shrink-0 shadow-xs">
            {initials(candidate.name)}
          </div>
          <div>
            <h4 className="text-sm font-bold text-text hover:text-indigo-600 transition-colors">
              {candidate.name}
            </h4>
            <div className="text-xs text-text-muted">{candidate.position || "Applicant"}</div>
          </div>
        </div>
        <StatusBadge text={candidate.status} />
      </div>

      <div className="grid grid-cols-2 gap-2 text-xs text-text-faint pt-1 border-t border-border/50">
        <div className="flex items-center gap-1.5 truncate">
          <Mail className="w-3.5 h-3.5 shrink-0" />
          <span className="truncate">{candidate.email || "—"}</span>
        </div>
        <div className="flex items-center gap-1.5 truncate">
          <Phone className="w-3.5 h-3.5 shrink-0" />
          <span className="truncate">{candidate.mobile || "—"}</span>
        </div>
        <div className="flex items-center gap-1.5 truncate">
          <Briefcase className="w-3.5 h-3.5 shrink-0" />
          <span>{candidate.experience ? `${candidate.experience} yrs exp` : "—"}</span>
        </div>
        <div className="flex items-center gap-1.5 truncate">
          <Calendar className="w-3.5 h-3.5 shrink-0" />
          <span>{fmtDate(candidate.date_created)}</span>
        </div>
      </div>
    </div>
  );
}

export default ApplicantCard;
