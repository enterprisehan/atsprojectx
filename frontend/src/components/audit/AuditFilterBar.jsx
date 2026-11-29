import React, { useState } from "react";
import {
  RotateCcw,
  Search,
  Filter,
  X,
  Calendar,
} from "lucide-react";
import { Button } from "../ui/Button.jsx";

const SERVICE_OPTIONS = [
  { value: "", label: "All Services" },
  { value: "job-service", label: "Job Service" },
  { value: "candidate-service", label: "Candidate Service" },
  { value: "application-service", label: "Application Service" },
  { value: "interview-service", label: "Interview Service" },
  { value: "offer-service", label: "Offer Service" },
  { value: "document-service", label: "Document Service" },
];

const OUTCOME_OPTIONS = [
  { value: "", label: "All Outcomes" },
  { value: "SUCCESS", label: "Success" },
  { value: "FAILED", label: "Failed" },
];

export function AuditFilterBar({ filters, onApply, onClear, loading = false }) {
  const [localFilters, setLocalFilters] = useState(filters);
  const [showAdvanced, setShowAdvanced] = useState(false);

  const handleChange = (field, value) => {
    const updated = { ...localFilters, [field]: value };
    setLocalFilters(updated);
    if (field === "sourceService" || field === "outcome") {
      onApply(updated);
    }
  };

  const handleSearchSubmit = (e) => {
    e?.preventDefault?.();
    onApply(localFilters);
  };

  const handleClear = () => {
    const emptyFilters = {
      from: "",
      to: "",
      sourceService: "",
      action: "",
      entityType: "",
      entityId: "",
      actor: "",
      outcome: "",
      tenantId: "",
    };
    setLocalFilters(emptyFilters);
    onClear();
  };

  const hasActiveFilters = Boolean(
    localFilters.action ||
    localFilters.sourceService ||
    localFilters.outcome ||
    localFilters.entityType ||
    localFilters.entityId ||
    localFilters.actor ||
    localFilters.from ||
    localFilters.to
  );

  return (
    <form onSubmit={handleSearchSubmit} className="space-y-3">
      {/* Standard Flat Toolbar with explicit styles to avoid text clipping */}
      <div className="flex flex-wrap items-center gap-3">
        {/* Search by Action Name */}
        <div className="relative flex-1 min-w-[240px] max-w-[380px]">
          <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-text-faint pointer-events-none" />
          <input
            type="text"
            placeholder="Search action e.g. JOB_CREATED..."
            value={localFilters.action || ""}
            onChange={(e) => handleChange("action", e.target.value)}
            className="w-full h-10 pl-9 pr-3 py-0 bg-surface text-text text-sm rounded-lg border border-border-strong transition-all outline-none placeholder:text-text-faint focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 leading-10"
          />
        </div>

        {/* Service Select */}
        <div className="w-44">
          <select
            value={localFilters.sourceService || ""}
            onChange={(e) => handleChange("sourceService", e.target.value)}
            className="w-full h-10 px-3 py-0 bg-surface text-text text-sm rounded-lg border border-border-strong transition-all outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 cursor-pointer leading-10"
          >
            {SERVICE_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>
        </div>

        {/* Outcome Select */}
        <div className="w-36">
          <select
            value={localFilters.outcome || ""}
            onChange={(e) => handleChange("outcome", e.target.value)}
            className="w-full h-10 px-3 py-0 bg-surface text-text text-sm rounded-lg border border-border-strong transition-all outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 cursor-pointer leading-10"
          >
            {OUTCOME_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>
        </div>

        {/* More Filters Toggle */}
        <Button
          type="button"
          variant="outline"
          size="sm"
          icon={Filter}
          onClick={() => setShowAdvanced((v) => !v)}
          className={`h-10 text-xs px-3.5 ${showAdvanced ? "border-primary text-primary bg-primary/5" : ""}`}
        >
          More Filters
        </Button>

        {/* Apply Search Button */}
        <Button
          type="submit"
          variant="primary"
          size="sm"
          icon={Search}
          disabled={loading}
          className="h-10 text-xs px-4"
        >
          Apply Filters
        </Button>

        {/* Clear Filters (shown when filters are active) */}
        {hasActiveFilters && (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            icon={X}
            onClick={handleClear}
            disabled={loading}
            className="h-10 text-xs text-text-muted hover:text-text px-3"
          >
            Clear filters
          </Button>
        )}
      </div>

      {/* Advanced Filter Drawer */}
      {showAdvanced && (
        <div className="p-4 bg-surface border border-border rounded-xl shadow-xs grid grid-cols-1 sm:grid-cols-2 md:grid-cols-4 gap-3 animate-in fade-in duration-150">
          <div>
            <label className="text-[11px] font-semibold text-text-muted mb-1 block">Entity Type</label>
            <input
              type="text"
              placeholder="e.g. job, candidate, application"
              value={localFilters.entityType || ""}
              onChange={(e) => handleChange("entityType", e.target.value)}
              className="w-full h-10 px-3 py-0 bg-surface text-text text-sm rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 leading-10"
            />
          </div>

          <div>
            <label className="text-[11px] font-semibold text-text-muted mb-1 block">Entity ID</label>
            <input
              type="text"
              placeholder="e.g. job-101, uuid"
              value={localFilters.entityId || ""}
              onChange={(e) => handleChange("entityId", e.target.value)}
              className="w-full h-10 px-3 py-0 bg-surface text-text text-sm rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 leading-10"
            />
          </div>

          <div>
            <label className="text-[11px] font-semibold text-text-muted mb-1 block">Actor (Name / ID)</label>
            <input
              type="text"
              placeholder="e.g. admin, recruiter"
              value={localFilters.actor || ""}
              onChange={(e) => handleChange("actor", e.target.value)}
              className="w-full h-10 px-3 py-0 bg-surface text-text text-sm rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 leading-10"
            />
          </div>

          <div>
            <label className="text-[11px] font-semibold text-text-muted mb-1 block">Date Range</label>
            <div className="flex items-center gap-1.5">
              <input
                type="date"
                value={localFilters.from ? localFilters.from.split("T")[0] : ""}
                onChange={(e) => handleChange("from", e.target.value ? `${e.target.value}T00:00:00+05:30` : "")}
                className="w-1/2 h-10 px-2 py-0 bg-surface text-text text-xs rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 leading-10"
                title="From Date"
              />
              <span className="text-text-faint text-xs">to</span>
              <input
                type="date"
                value={localFilters.to ? localFilters.to.split("T")[0] : ""}
                onChange={(e) => handleChange("to", e.target.value ? `${e.target.value}T23:59:59.999+05:30` : "")}
                className="w-1/2 h-10 px-2 py-0 bg-surface text-text text-xs rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20 leading-10"
                title="To Date"
              />
            </div>
          </div>
        </div>
      )}
    </form>
  );
}
