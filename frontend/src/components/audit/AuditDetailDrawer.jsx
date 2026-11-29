import React, { useState, useEffect } from "react";
import {
  X,
  Copy,
  Check,
  Calendar,
  User,
  Shield,
  Layers,
  FileText,
  Clock,
  Server,
  Activity,
  ChevronDown,
  ChevronRight,
  AlertCircle,
} from "lucide-react";
import { getAuditEventById } from "../../lib/auditApi.js";
import { fmtDateTimeIST } from "../../lib/format.js";
import { StatusBadge } from "../ats/StatusBadge.jsx";
import { Button } from "../ui/Button.jsx";

export function AuditDetailDrawer({ eventId, onClose }) {
  const [event, setEvent] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [copied, setCopied] = useState(false);
  const [contextExpanded, setContextExpanded] = useState(false);

  useEffect(() => {
    let isMounted = true;
    if (!eventId) return;

    setLoading(true);
    setError(null);

    getAuditEventById(eventId)
      .then((data) => {
        if (isMounted) {
          setEvent(data);
          setLoading(false);
        }
      })
      .catch((err) => {
        if (isMounted) {
          setError(err?.message || "Failed to load audit event details.");
          setLoading(false);
        }
      });

    return () => {
      isMounted = false;
    };
  }, [eventId]);

  const copyToClipboard = (text) => {
    if (!text) return;
    navigator.clipboard?.writeText(text);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  if (!eventId) return null;

  return (
    <div
      className="fixed inset-0 z-50 overflow-hidden bg-black/40 backdrop-blur-xs flex justify-end transition-opacity"
      role="dialog"
      aria-modal="true"
    >
      <div className="w-full max-w-xl bg-surface border-l border-border h-full flex flex-col shadow-2xl animate-in slide-in-from-right duration-200">
        {/* Header */}
        <div className="px-5 py-4 border-b border-border flex items-center justify-between bg-surface-2/50">
          <div className="flex items-center gap-2">
            <Activity className="w-5 h-5 text-indigo-500" />
            <div>
              <h2 className="text-sm font-bold text-text">Audit Event Details</h2>
              <p className="text-[11px] text-text-muted">
                {event?.event_id ? `Event ID: ${event.event_id}` : "Inspection Record"}
              </p>
            </div>
          </div>
          <button
            onClick={onClose}
            className="p-1 rounded-lg text-text-muted hover:text-text hover:bg-surface-2 transition-colors"
            aria-label="Close drawer"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Content Body */}
        <div className="flex-1 overflow-y-auto p-5 space-y-5 text-xs text-text">
          {loading ? (
            <div className="py-16 text-center space-y-3">
              <div className="w-6 h-6 border-2 border-indigo-500 border-t-transparent rounded-full animate-spin mx-auto" />
              <p className="text-text-muted text-xs">Loading event payload...</p>
            </div>
          ) : error ? (
            <div className="p-4 rounded-xl border border-rose-200 bg-rose-50 dark:bg-rose-950/40 text-rose-700 dark:text-rose-300 flex items-start gap-2.5">
              <AlertCircle className="w-4 h-4 mt-0.5 shrink-0" />
              <div>
                <p className="font-semibold text-xs">Failed to load details</p>
                <p className="text-[11px] opacity-90 mt-0.5">{error}</p>
              </div>
            </div>
          ) : event ? (
            <>
              {/* Event Information Section */}
              <div className="space-y-2.5">
                <h3 className="text-[11px] font-bold text-text-muted uppercase tracking-wider flex items-center gap-1.5">
                  <FileText className="w-3.5 h-3.5 text-indigo-500" />
                  Event Information
                </h3>
                <div className="grid grid-cols-2 gap-2 bg-surface-2/60 p-3 rounded-xl border border-border/70">
                  <div>
                    <span className="text-[10.5px] text-text-faint">Action:</span>
                    <div className="mt-0.5">
                      <StatusBadge text={event.action || "UNKNOWN"} color="violet" />
                    </div>
                  </div>
                  <div>
                    <span className="text-[10.5px] text-text-faint">Outcome:</span>
                    <div className="mt-0.5">
                      <StatusBadge
                        text={event.outcome || "SUCCESS"}
                        color={(event.outcome || "SUCCESS").toUpperCase() === "SUCCESS" ? "emerald" : "rose"}
                      />
                    </div>
                  </div>
                  <div>
                    <span className="text-[10.5px] text-text-faint">Module:</span>
                    <p className="font-semibold text-text">{event.module || "—"}</p>
                  </div>
                  <div>
                    <span className="text-[10.5px] text-text-faint">Source Service:</span>
                    <p className="font-semibold text-text">{event.source_service || "—"}</p>
                  </div>
                  <div>
                    <span className="text-[10.5px] text-text-faint">Entity Type:</span>
                    <p className="font-semibold text-text capitalize">{event.entity_type || "—"}</p>
                  </div>
                  <div>
                    <span className="text-[10.5px] text-text-faint">Entity ID:</span>
                    <p className="font-mono text-[11px] text-text truncate">{event.entity_id || "—"}</p>
                  </div>
                </div>
              </div>

              {/* Actor Information Section */}
              <div className="space-y-2.5">
                <h3 className="text-[11px] font-bold text-text-muted uppercase tracking-wider flex items-center gap-1.5">
                  <User className="w-3.5 h-3.5 text-indigo-500" />
                  Actor Information
                </h3>
                <div className="grid grid-cols-3 gap-2 bg-surface-2/60 p-3 rounded-xl border border-border/70">
                  <div>
                    <span className="text-[10.5px] text-text-faint">Actor Name:</span>
                    <p className="font-semibold text-text">{event.actor_name || "System"}</p>
                  </div>
                  <div>
                    <span className="text-[10.5px] text-text-faint">Role:</span>
                    <p className="font-semibold text-text">{event.actor_role || "—"}</p>
                  </div>
                  <div>
                    <span className="text-[10.5px] text-text-faint">Actor ID:</span>
                    <p className="font-mono text-[11px] text-text">{event.actor_id ?? "—"}</p>
                  </div>
                </div>
              </div>

              {/* Event Description & Timestamps */}
              <div className="space-y-2.5">
                <h3 className="text-[11px] font-bold text-text-muted uppercase tracking-wider flex items-center gap-1.5">
                  <Clock className="w-3.5 h-3.5 text-indigo-500" />
                  Event Description & Timing
                </h3>
                <div className="bg-surface-2/60 p-3 rounded-xl border border-border/70 space-y-2.5">
                  <div>
                    <span className="text-[10.5px] text-text-faint">Description:</span>
                    <p className="text-text mt-0.5 leading-relaxed">{event.detail || "No description provided."}</p>
                  </div>
                  {event.reason && (
                    <div>
                      <span className="text-[10.5px] text-text-faint">Reason:</span>
                      <p className="text-text mt-0.5 leading-relaxed italic">{event.reason}</p>
                    </div>
                  )}
                  <div className="grid grid-cols-2 gap-2 pt-1.5 border-t border-border/70">
                    <div>
                      <span className="text-[10.5px] text-text-faint">Occurred At:</span>
                      <p className="text-text font-medium">{fmtDateTimeIST(event.occurred_at || event.created_at, { seconds: true })}</p>
                    </div>
                    <div>
                      <span className="text-[10.5px] text-text-faint">Ingested At:</span>
                      <p className="text-text font-medium">{fmtDateTimeIST(event.ingested_at, { seconds: true })}</p>
                    </div>
                  </div>
                </div>
              </div>

              {/* Change Details (Previous vs New Value) */}
              {(event.previous_value || event.new_value) && (
                <div className="space-y-2.5">
                  <h3 className="text-[11px] font-bold text-text-muted uppercase tracking-wider flex items-center gap-1.5">
                    <Layers className="w-3.5 h-3.5 text-indigo-500" />
                    State Changes
                  </h3>
                  <div className="grid grid-cols-1 md:grid-cols-2 gap-2">
                    <div className="bg-surface-2/60 p-3 rounded-xl border border-border/70 space-y-1">
                      <span className="text-[10.5px] font-semibold text-rose-600 dark:text-rose-400">Previous Value</span>
                      <pre className="text-[11px] font-mono bg-surface p-2 rounded-lg border border-border overflow-x-auto text-text max-h-36">
                        {event.previous_value || "—"}
                      </pre>
                    </div>
                    <div className="bg-surface-2/60 p-3 rounded-xl border border-border/70 space-y-1">
                      <span className="text-[10.5px] font-semibold text-emerald-600 dark:text-emerald-400">New Value</span>
                      <pre className="text-[11px] font-mono bg-surface p-2 rounded-lg border border-border overflow-x-auto text-text max-h-36">
                        {event.new_value || "—"}
                      </pre>
                    </div>
                  </div>
                </div>
              )}

              {/* Trace Information */}
              <div className="space-y-2.5">
                <h3 className="text-[11px] font-bold text-text-muted uppercase tracking-wider flex items-center gap-1.5">
                  <Shield className="w-3.5 h-3.5 text-indigo-500" />
                  Distributed Tracing
                </h3>
                <div className="bg-surface-2/60 p-3 rounded-xl border border-border/70 flex items-center justify-between">
                  <div className="min-w-0 flex-1 mr-2">
                    <span className="text-[10.5px] text-text-faint">Correlation ID:</span>
                    <p className="font-mono text-[11px] text-text truncate">
                      {event.correlation_id || "—"}
                    </p>
                  </div>
                  {event.correlation_id && (
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => copyToClipboard(event.correlation_id)}
                      icon={copied ? Check : Copy}
                      className="text-xs shrink-0"
                    >
                      {copied ? "Copied" : "Copy Trace ID"}
                    </Button>
                  )}
                </div>
              </div>

              {/* Additional Context (Collapsible) */}
              <div className="border border-border rounded-xl overflow-hidden bg-surface-2/40">
                <button
                  type="button"
                  onClick={() => setContextExpanded((v) => !v)}
                  className="w-full px-4 py-3 flex items-center justify-between text-left text-xs font-semibold text-text hover:bg-surface-2 transition-colors"
                >
                  <span className="flex items-center gap-1.5">
                    <Server className="w-3.5 h-3.5 text-indigo-500" />
                    Additional Context (IP, Agent, Metadata)
                  </span>
                  {contextExpanded ? <ChevronDown className="w-4 h-4" /> : <ChevronRight className="w-4 h-4" />}
                </button>
                {contextExpanded && (
                  <div className="p-4 pt-1 border-t border-border space-y-3 bg-surface/50">
                    <div className="grid grid-cols-2 gap-2">
                      <div>
                        <span className="text-[10.5px] text-text-faint">IP Address:</span>
                        <p className="font-mono text-[11px] text-text">{event.ip_address || "—"}</p>
                      </div>
                      <div>
                        <span className="text-[10.5px] text-text-faint">Tenant ID:</span>
                        <p className="font-mono text-[11px] text-text">{event.tenant_id || "—"}</p>
                      </div>
                    </div>
                    <div>
                      <span className="text-[10.5px] text-text-faint">User Agent:</span>
                      <p className="text-[11px] font-mono text-text-muted break-all mt-0.5">
                        {event.user_agent || "—"}
                      </p>
                    </div>
                    {event.metadata && Object.keys(event.metadata).length > 0 && (
                      <div>
                        <span className="text-[10.5px] text-text-faint">Metadata:</span>
                        <pre className="text-[11px] font-mono bg-surface p-2 rounded-lg border border-border overflow-x-auto text-text max-h-48 mt-1">
                          {JSON.stringify(event.metadata, null, 2)}
                        </pre>
                      </div>
                    )}
                  </div>
                )}
              </div>
            </>
          ) : null}
        </div>

        {/* Footer */}
        <div className="p-3.5 border-t border-border flex justify-end bg-surface-2/50">
          <Button variant="outline" size="sm" onClick={onClose}>
            Close
          </Button>
        </div>
      </div>
    </div>
  );
}

