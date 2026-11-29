import React from "react";
import {
  Mail,
  Phone,
  Briefcase,
  Calendar,
  Building,
  User,
  ArrowRightCircle,
  Edit3,
  Download,
  DollarSign,
  FileText,
} from "lucide-react";
import { Badge } from "../ui/primitives.jsx";
import { initials, fmtDate } from "../../lib/format.js";
import { applicationStatusLabel } from "../../lib/constants.js";

function shortId(id) {
  return id ? String(id).slice(0, 8) : "—";
}

export function CandidateCard({
  item,
  isSelected = false,
  onToggleSelect,
  canBulk = false,
  canMove = false,
  isStatusActionable = () => false,
  onViewDetails,
  onOpenStatus,
  onEdit,
  onDownloadResume,
  onSalaryInsight,
  onRateCard,
  canRateCard = false,
  canEdit = false,
}) {
  if (!item) return null;

  const {
    id,
    candidateId,
    applicationId,
    jobId,
    name,
    currentCompany,
    role,
    position,
    client,
    department,
    hiringManager,
    experience,
    email,
    mobile,
    status,
    dateCreated,
    resumePresent,
    candidate,
    application,
  } = item;

  const roleTitle = role || position || "—";
  const actionable = isStatusActionable(status);

  return (
    <div
      data-testid={`candidate-card-${id}`}
      className={`p-4 rounded-xl border bg-surface transition-all duration-150 space-y-3 shadow-xs ${
        isSelected
          ? "border-indigo-500/60 ring-2 ring-indigo-500/20 bg-indigo-50/20 dark:bg-indigo-950/20"
          : "border-border hover:border-border-strong"
      }`}
    >
      {/* Top Header: Selection Checkbox, Avatar, Name & Status Badge */}
      <div className="flex items-start justify-between gap-2.5">
        <div className="flex items-start gap-3 min-w-0">
          {canBulk && (
            <input
              type="checkbox"
              aria-label={`Select candidate ${name || candidateId}`}
              className="mt-1 rounded border-border-strong text-indigo-600 focus:ring-indigo-500/20 cursor-pointer shrink-0"
              checked={isSelected}
              onChange={(e) => onToggleSelect?.(e.target.checked)}
            />
          )}
          <div className="w-10 h-10 rounded-full bg-gradient-to-tr from-indigo-600 to-violet-600 text-white font-bold text-xs flex items-center justify-center shrink-0 shadow-xs">
            {initials(name)}
          </div>
          <div className="min-w-0">
            <button
              type="button"
              className="text-left font-bold text-sm text-text hover:text-indigo-600 transition-colors truncate block max-w-[200px] cursor-pointer"
              onClick={() => onViewDetails?.(candidateId, applicationId)}
              title={name}
            >
              {name || "Unnamed"}
            </button>
            {currentCompany && (
              <div className="text-[11.5px] text-text-faint truncate">{currentCompany}</div>
            )}
          </div>
        </div>

        {/* Status Badge */}
        <div className="shrink-0">
          {status ? (
            actionable ? (
              <button
                type="button"
                className="cursor-pointer text-left leading-5"
                title={`Move this application (#${shortId(jobId)})`}
                onClick={() => onOpenStatus?.(candidate, application)}
              >
                <Badge text={applicationStatusLabel(status)} />
              </button>
            ) : (
              <Badge text={applicationStatusLabel(status)} />
            )
          ) : (
            <span className="text-xs text-text-faint">No application</span>
          )}
        </div>
      </div>

      {/* Meta Identifiers: Application ID, Job ID, Role, Client */}
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs pt-1 border-t border-border/50">
        {applicationId ? (
          <button
            type="button"
            onClick={() => onViewDetails?.(candidateId, applicationId)}
            className="font-bold text-primary hover:text-indigo-600 transition-colors cursor-pointer"
            title={`Application #${applicationId}`}
          >
            App #{shortId(applicationId)}
          </button>
        ) : (
          <span className="text-text-faint">No App</span>
        )}

        {jobId && (
          <span className="font-semibold text-text-muted" title={`Job #${jobId}`}>
            Job #{shortId(jobId)}
          </span>
        )}

        <span className="font-medium text-text-muted truncate max-w-[160px]" title={roleTitle}>
          {roleTitle}
        </span>

        {client && (
          <span className="text-text-faint truncate max-w-[120px]" title={client}>
            • {client}
          </span>
        )}
      </div>

      {/* Quick Info Grid: Experience, Department, Email, Mobile */}
      <div className="grid grid-cols-2 gap-2 text-xs text-text-muted pt-1">
        <div className="flex items-center gap-1.5 truncate">
          <Briefcase className="w-3.5 h-3.5 text-text-faint shrink-0" />
          <span className="truncate">
            {experience ? `${experience} yr${Number(experience) === 1 ? "" : "s"} exp` : "Exp: —"}
          </span>
        </div>

        <div className="flex items-center gap-1.5 truncate">
          <Calendar className="w-3.5 h-3.5 text-text-faint shrink-0" />
          <span className="truncate">{fmtDate(dateCreated)}</span>
        </div>

        <div className="flex items-center gap-1.5 truncate">
          <Mail className="w-3.5 h-3.5 text-text-faint shrink-0" />
          <span className="truncate" title={email || "—"}>
            {email || "—"}
          </span>
        </div>

        <div className="flex items-center gap-1.5 truncate">
          <Phone className="w-3.5 h-3.5 text-text-faint shrink-0" />
          <span className="truncate">{mobile || "—"}</span>
        </div>

        {department && department !== "—" && (
          <div className="flex items-center gap-1.5 truncate">
            <Building className="w-3.5 h-3.5 text-text-faint shrink-0" />
            <span className="truncate">{department}</span>
          </div>
        )}

        {hiringManager && hiringManager !== "—" && (
          <div className="flex items-center gap-1.5 truncate">
            <User className="w-3.5 h-3.5 text-text-faint shrink-0" />
            <span className="truncate">{hiringManager}</span>
          </div>
        )}
      </div>

      {/* Touch-Friendly Action Toolbar */}
      <div className="flex items-center justify-between gap-1 pt-2 border-t border-border/60">
        <div className="flex items-center gap-1.5">
          {(canMove || actionable) && (
            <button
              type="button"
              className={`h-8 px-2.5 rounded-lg border text-xs font-semibold flex items-center gap-1.5 transition-colors ${
                application
                  ? "border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 cursor-pointer"
                  : "border-border bg-surface text-text-faint opacity-40 cursor-not-allowed"
              }`}
              title={application ? "Update Status / Move Pipeline" : "No application to move"}
              aria-label="Update Status / Move Pipeline"
              disabled={!application}
              onClick={() => application && onOpenStatus?.(candidate, application)}
            >
              <ArrowRightCircle className="w-3.5 h-3.5" />
              <span>Status</span>
            </button>
          )}

          {canEdit && (
            <button
              type="button"
              className="w-8 h-8 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors cursor-pointer"
              title="Edit candidate"
              aria-label="Edit candidate"
              onClick={() => onEdit?.(candidateId)}
            >
              <Edit3 className="w-3.5 h-3.5" />
            </button>
          )}

          <button
            type="button"
            className={`w-8 h-8 rounded-lg border flex items-center justify-center transition-colors ${
              resumePresent
                ? "border-emerald-500/30 bg-emerald-50 text-emerald-600 dark:bg-emerald-950 dark:text-emerald-400 hover:bg-emerald-100 cursor-pointer"
                : "border-border bg-surface text-text-faint opacity-40 cursor-not-allowed"
            }`}
            title={resumePresent ? "Download résumé" : "No résumé attached"}
            aria-label="Download résumé"
            disabled={!resumePresent}
            onClick={() => onDownloadResume?.(candidateId)}
          >
            <Download className="w-3.5 h-3.5" />
          </button>

          <button
            type="button"
            className="w-8 h-8 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors cursor-pointer"
            title="Salary insight (market)"
            aria-label="Salary insight"
            onClick={() => onSalaryInsight?.(item)}
          >
            <DollarSign className="w-3.5 h-3.5" />
          </button>

          {canRateCard && (
            <button
              type="button"
              className="w-8 h-8 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors cursor-pointer"
              title="Rate card"
              aria-label="Rate card"
              onClick={() => onRateCard?.(candidate, applicationId)}
            >
              <FileText className="w-3.5 h-3.5" />
            </button>
          )}
        </div>

        <button
          type="button"
          onClick={() => onViewDetails?.(candidateId, applicationId)}
          className="text-xs font-semibold text-primary hover:text-indigo-600 transition-colors px-2 py-1 cursor-pointer"
        >
          Details →
        </button>
      </div>
    </div>
  );
}

export default CandidateCard;

