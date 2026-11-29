import React, { useState, useEffect, useCallback, useMemo } from "react";
import {
  RotateCcw,
  Copy,
  Check,
  Eye,
  FileText,
  Clock,
  Layers,
  Search,
  Sparkles,
  Inbox,
  Workflow,
  ShieldCheck,
  Shield,
  Download,
} from "lucide-react";
import { getAuditEvents } from "../lib/auditApi.js";
import { fmtDateTimeIST, fmtTimeIST } from "../lib/format.js";
import { actionLabel } from "../lib/constants.js";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { DataTable } from "../components/ui/DataTable.jsx";
import { Button } from "../components/ui/Button.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";
import { AuditOverviewCards } from "../components/audit/AuditOverviewCards.jsx";
import { AuditFilterBar } from "../components/audit/AuditFilterBar.jsx";
import { AuditDetailDrawer } from "../components/audit/AuditDetailDrawer.jsx";
import { ApplicationFlowView } from "../components/audit/ApplicationFlowView.jsx";

const PAGE_SIZE = 50;

export default function Audit() {
  const [activeTab, setActiveTab] = useState("logs"); // "logs" | "flow"
  const [events, setEvents] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [lastRefreshed, setLastRefreshed] = useState(new Date());
  const [pageIndex, setPageIndex] = useState(1);
  const [selectedEventId, setSelectedEventId] = useState(null);
  const [copiedTraceId, setCopiedTraceId] = useState(null);

  const [filters, setFilters] = useState({
    from: "",
    to: "",
    sourceService: "",
    action: "",
    entityType: "",
    entityId: "",
    actor: "",
    outcome: "",
  });

  const fetchRecords = useCallback(async (currentFilters, page) => {
    setLoading(true);
    setError(null);
    try {
      const offset = (page - 1) * PAGE_SIZE;
      const data = await getAuditEvents({
        ...currentFilters,
        limit: PAGE_SIZE,
        offset,
      });
      setEvents(data);
      setLastRefreshed(new Date());
    } catch (err) {
      setError(err?.message || "Failed to load audit records.");
      setEvents([]);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    fetchRecords(filters, pageIndex);
  }, [fetchRecords, filters, pageIndex]);

  const handleApplyFilters = (newFilters) => {
    setFilters(newFilters);
    setPageIndex(1);
  };

  const handleClearFilters = () => {
    const emptyFilters = {
      from: "",
      to: "",
      sourceService: "",
      action: "",
      entityType: "",
      entityId: "",
      actor: "",
      outcome: "",
    };
    setFilters(emptyFilters);
    setPageIndex(1);
  };

  const handleRefresh = () => {
    fetchRecords(filters, pageIndex);
  };

  const handleExportJson = () => {
    if (!events.length) return;
    const blob = new Blob([JSON.stringify(events, null, 2)], {
      type: "application/json",
    });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `audit-logs-${new Date().toISOString().slice(0, 10)}.json`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const handleCopyTrace = (e, traceId) => {
    e.stopPropagation();
    if (!traceId) return;
    navigator.clipboard?.writeText(traceId);
    setCopiedTraceId(traceId);
    setTimeout(() => setCopiedTraceId(null), 2000);
  };

  // TanStack DataTable Columns
  const columns = useMemo(
    () => [
      {
        accessorKey: "occurred_at",
        header: "Timestamp",
        cell: ({ row }) => (
          <div className="flex flex-col text-[11.5px] leading-tight">
            <span className="font-semibold text-text whitespace-nowrap">
              {fmtDateTimeIST(row.original.occurred_at || row.original.created_at)}
            </span>
          </div>
        ),
      },
      {
        accessorKey: "action",
        header: "Action",
        cell: ({ row }) => {
          const action = row.original.action || "";
          return (
            <StatusBadge
              text={actionLabel(action) || action}
              color="indigo"
            />
          );
        },
      },
      {
        accessorKey: "module",
        header: "Module",
        cell: ({ row }) => (
          <span className="inline-flex items-center px-2 py-0.5 rounded text-[10.5px] font-bold text-text bg-surface-2 border border-border uppercase tracking-wide">
            {row.original.module || "—"}
          </span>
        ),
      },
      {
        accessorKey: "source_service",
        header: "Service",
        cell: ({ row }) => (
          <span className="text-xs font-semibold text-text-muted">
            {row.original.source_service || "—"}
          </span>
        ),
      },
      {
        accessorKey: "entity_type",
        header: "Entity",
        cell: ({ row }) => (
          <span className="text-xs text-text font-medium">
            <span className="capitalize">{row.original.entity_type || "—"}</span>
            {row.original.entity_id ? (
              <span className="text-primary font-mono text-[11px] ml-1 bg-primary/10 px-1.5 py-0.5 rounded border border-primary/20">
                #{row.original.entity_id}
              </span>
            ) : null}
          </span>
        ),
      },
      {
        accessorKey: "actor_name",
        header: "Actor",
        cell: ({ row }) => (
          <div className="flex flex-col text-xs leading-tight">
            <span className="font-bold text-text truncate max-w-[140px]">
              {row.original.actor_name || "System"}
            </span>
            <span className="text-[10px] text-text-faint">
              {row.original.actor_role || "—"}
            </span>
          </div>
        ),
      },
      {
        accessorKey: "outcome",
        header: "Outcome",
        cell: ({ row }) => {
          const outcome = (row.original.outcome || "SUCCESS").toUpperCase();
          const isSuccess = outcome === "SUCCESS";
          return (
            <StatusBadge
              text={outcome}
              color={isSuccess ? "emerald" : "rose"}
            />
          );
        },
      },
      {
        accessorKey: "detail",
        header: "Description",
        cell: ({ row }) => (
          <span
            className="text-xs text-text line-clamp-1 max-w-[220px]"
            title={row.original.detail}
          >
            {row.original.detail || "—"}
          </span>
        ),
      },
      {
        accessorKey: "correlation_id",
        header: "Correlation ID",
        cell: ({ row }) => {
          const cid = row.original.correlation_id;
          if (!cid) return <span className="text-text-faint text-xs">—</span>;
          const isCopied = copiedTraceId === cid;
          return (
            <div className="flex items-center gap-1.5 font-mono text-[11px] text-text-muted">
              <span className="truncate max-w-[90px]" title={cid}>
                {cid}
              </span>
              <button
                type="button"
                onClick={(e) => handleCopyTrace(e, cid)}
                className="p-1 rounded-md hover:bg-surface-2 text-text-faint hover:text-text transition-colors cursor-pointer"
                title="Copy full correlation ID"
                aria-label="Copy correlation ID"
              >
                {isCopied ? <Check className="w-3.5 h-3.5 text-emerald-500" /> : <Copy className="w-3.5 h-3.5" />}
              </button>
            </div>
          );
        },
      },
      {
        id: "actions",
        header: "Details",
        cell: ({ row }) => (
          <Button
            variant="ghost"
            size="sm"
            icon={Eye}
            onClick={() => {
              const idToSelect = row.original.event_id || row.original.id;
              setSelectedEventId(idToSelect);
            }}
            className="text-xs text-primary hover:text-primary-hover hover:bg-primary-soft"
          >
            View
          </Button>
        ),
      },
    ],
    [copiedTraceId]
  );

  const hasNextPage = events.length === PAGE_SIZE;

  return (
    <div className="space-y-4">
      {/* 1. Page Header (Modern Enterprise Minimalist) */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-xl font-bold text-text">Audit Logs</h1>
            <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-[11px] font-semibold bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border border-emerald-500/20">
              <ShieldCheck className="w-3 h-3" />
              Verified Immutable
            </span>
          </div>
          <p className="text-xs text-text-muted mt-0.5">
            Real-time business audit trail and activity log across all Talent Hiring services.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <div className="hidden sm:flex items-center gap-1.5 text-xs text-text-faint mr-1">
            <Clock className="w-3.5 h-3.5 text-primary" />
            <span>{fmtTimeIST(lastRefreshed)}</span>
          </div>

          <Button
            variant="outline"
            size="sm"
            onClick={handleExportJson}
            disabled={loading || events.length === 0}
            icon={Download}
            className="text-xs h-9 px-3"
          >
            Export JSON
          </Button>

          <Button
            variant="outline"
            size="sm"
            onClick={handleRefresh}
            disabled={loading}
            icon={RotateCcw}
            className="text-xs h-9 px-3"
          >
            Refresh
          </Button>
        </div>
      </div>

      {/* 2. Modern Metric Cards */}
      <AuditOverviewCards events={events} loading={loading} />

      {/* 3. Sleek Segmented Switcher Tabs */}
      <div className="flex items-center p-1 bg-surface-2 border border-border rounded-xl w-fit gap-1">
        <button
          type="button"
          onClick={() => setActiveTab("logs")}
          className={`flex items-center gap-2 px-3.5 py-1.5 rounded-lg text-xs font-bold transition-all duration-150 cursor-pointer ${
            activeTab === "logs"
              ? "bg-surface text-primary shadow-xs border border-border"
              : "text-text-muted hover:text-text hover:bg-surface-2/60"
          }`}
        >
          <Layers className="w-4 h-4 text-primary" />
          <span>Audit Logs ({events.length})</span>
        </button>

        <button
          type="button"
          onClick={() => setActiveTab("flow")}
          className={`flex items-center gap-2 px-3.5 py-1.5 rounded-lg text-xs font-bold transition-all duration-150 cursor-pointer ${
            activeTab === "flow"
              ? "bg-surface text-primary shadow-xs border border-border"
              : "text-text-muted hover:text-text hover:bg-surface-2/60"
          }`}
        >
          <Workflow className="w-4 h-4 text-primary" />
          <span>Application Flow View</span>
        </button>
      </div>

      {activeTab === "flow" ? (
        <ApplicationFlowView
          events={events}
          onSelectEvent={(id) => setSelectedEventId(id)}
        />
      ) : (
        <>
          {/* 4. Compact Filter Bar */}
          <AuditFilterBar
            filters={filters}
            onApply={handleApplyFilters}
            onClear={handleClearFilters}
            loading={loading}
          />

          {/* 5. Table Section */}
          {error ? (
            <ErrorBox err={error} />
          ) : (
            <div className="space-y-3">
              <DataTable
                data={events}
                columns={columns}
                loading={loading}
                emptyMessage="No matching business audit events recorded."
                pageSize={PAGE_SIZE}
                enableColumnToggle={true}
              />

              {/* Server-Side Pagination Bar */}
              <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 px-2 py-1.5 text-xs text-text-muted border-t border-border/80">
                <div className="flex items-center gap-2">
                  <span className="font-medium text-text">
                    Current Batch: <strong>{events.length}</strong> events loaded
                  </span>
                </div>
                <div className="flex items-center gap-2">
                  <span>Page <strong>{pageIndex}</strong></span>
                  <div className="flex items-center gap-1.5">
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={pageIndex <= 1 || loading}
                      onClick={() => setPageIndex((p) => Math.max(p - 1, 1))}
                      className="px-2.5 py-1 text-xs"
                    >
                      Previous
                    </Button>
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={!hasNextPage || loading}
                      onClick={() => setPageIndex((p) => p + 1)}
                      className="px-2.5 py-1 text-xs"
                    >
                      Next
                    </Button>
                  </div>
                </div>
              </div>
            </div>
          )}
        </>
      )}

      {/* Detail Slide-Over Drawer */}
      {selectedEventId && (
        <AuditDetailDrawer
          eventId={selectedEventId}
          onClose={() => setSelectedEventId(null)}
        />
      )}
    </div>
  );
}
