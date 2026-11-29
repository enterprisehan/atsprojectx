import React, { useCallback, useEffect, useState } from "react";
import { api, unwrap } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { fmtDate, fmtDateTime } from "../lib/format.js";
import { toProjectDateTime } from "../lib/interviewApi.js";
import { emit, EVT } from "../lib/events.js";
import { Badge, CenterLoad } from "../components/ui/primitives.jsx";
import JavaOffersSection from "../components/offers/JavaOffersSection.jsx";
import CandidateTimeline from "../components/ats/CandidateTimeline.jsx";
import { User, Briefcase, DollarSign, Clock, FileText, Calendar, Download, Video, MapPin, ExternalLink, Users } from "lucide-react";
import { downloadResume } from "../lib/download.js";

export default function CandidateDetailModal({ id, applicationId, onClose }) {
  const toast = useToast();
  const [c, setC] = useState(null);
  const [activeTab, setActiveTab] = useState("overview");

  const [timeline, setTimeline] = useState([]);
  const [timelineLoading, setTimelineLoading] = useState(false);
  const [timelineError, setTimelineError] = useState(null);

  const [interviews, setInterviews] = useState([]);
  const [interviewsLoading, setInterviewsLoading] = useState(false);
  const [interviewsError, setInterviewsError] = useState(null);

  useEffect(() => {
    if (!applicationId) return;

    if (activeTab === "timeline") {
      setTimelineLoading(true);
      setTimelineError(null);
      api
        .get(`/applications/${applicationId}/timeline`)
        .then((r) => {
          setTimeline(unwrap(r) || []);
        })
        .catch((err) => {
          setTimelineError(err.message || "Failed to load timeline.");
        })
        .finally(() => {
          setTimelineLoading(false);
        });
    } else if (activeTab === "interviews") {
      setInterviewsLoading(true);
      setInterviewsError(null);
      api
        .get(`/interviews?applicationId=${encodeURIComponent(applicationId)}&size=100`)
        .then((r) => {
          const data = unwrap(r);
          setInterviews(Array.isArray(data) ? data : data?.items || []);
        })
        .catch((err) => {
          setInterviewsError(err.message || "Failed to load interviews.");
        })
        .finally(() => {
          setInterviewsLoading(false);
        });
    }
  }, [applicationId, activeTab]);

  const load = useCallback(async () => {
    try {
      const cand = (await api.get(`/candidates/${id}`)).data;
      setC(cand);
    } catch (err) {
      toast(err.message, "err");
      onClose();
    }
  }, [id, toast, onClose]);

  useEffect(() => {
    load();
  }, [load]);

  if (!c) {
    return (
      <div className="modal">
        <div className="modal-body">
          <CenterLoad />
        </div>
      </div>
    );
  }

  return (
    <>
      <div className="modal modal-lg max-w-2xl bg-surface border border-border shadow-2xl flex flex-col h-[520px] rounded-xl overflow-hidden">
        {/* Header */}
        <div className="modal-head flex-none border-b border-border bg-surface-2 px-5 py-4">
          <div className="flex items-center gap-2">
            {/* No status badge: pipeline status belongs to each application
                (Application Service), not to CandidateResponse. */}
            <h3 className="text-base font-black text-text">{c.name}</h3>
            {applicationId && (
              <span
                className="text-[11px] font-semibold text-primary bg-primary/10 border border-primary/20 px-2 py-0.5 rounded-md"
                title={`Application ${applicationId}`}
              >
                App #{String(applicationId).slice(0, 8)}
              </span>
            )}
          </div>
          <div className="spacer" />
          <button className="text-text-muted hover:text-text text-sm font-bold cursor-pointer" onClick={onClose}>
            ✕
          </button>
        </div>

        {/* Navigation Tabs */}
        <div className="flex border-b border-border bg-surface-2/40 px-5 flex-none">
          {["overview", "offers", "timeline", "interviews"].map((tab) => (
            <button
              key={tab}
              onClick={() => setActiveTab(tab)}
              className={`px-4 py-2.5 text-xs font-bold uppercase tracking-wider border-b-2 transition-all cursor-pointer ${
                activeTab === tab
                  ? "border-primary text-primary font-black"
                  : "border-transparent text-text-faint hover:text-text-muted"
              }`}
            >
              {tab.replace("_", " ")}
            </button>
          ))}
        </div>

        {/* Tab Content */}
        <div className="modal-body flex-1 overflow-y-auto p-5">
          {activeTab === "overview" && (
            <div className="space-y-4">
              <div className="grid grid-cols-2 gap-4">
                <div className="p-3.5 bg-surface-2 border border-border rounded-xl space-y-1">
                  <span className="text-[10px] font-bold text-text-faint uppercase block">Basic Info</span>
                  <span className="text-xs font-semibold text-text block truncate">{c.email}</span>
                  <span className="text-xs font-semibold text-text block mt-1">{c.mobile || "No Mobile number"}</span>
                </div>
                <div className="p-3.5 bg-surface-2 border border-border rounded-xl space-y-1">
                  <span className="text-[10px] font-bold text-text-faint uppercase block">Requisition Target</span>
                  <span className="text-xs font-semibold text-text block truncate">{c.position || "—"}</span>
                  <span className="text-[11px] text-text-muted block mt-1">{c.client || "No Client specified"}</span>
                  {applicationId && (
                    <span className="text-[10px] text-text-faint font-mono block mt-1" title={String(applicationId)}>
                      App ID: #{String(applicationId).slice(0, 8)}
                    </span>
                  )}
                </div>
                <div className="p-3.5 bg-surface-2 border border-border rounded-xl space-y-1">
                  <span className="text-[10px] font-bold text-text-faint uppercase block">Experience</span>
                  <span className="text-xs font-semibold text-text block">{c.experience || "—"} Years</span>
                </div>
                <div className="p-3.5 bg-surface-2 border border-border rounded-xl space-y-1">
                  <span className="text-[10px] font-bold text-text-faint uppercase block">Compensation (CTC)</span>
                  <span className="text-xs font-semibold text-text block">
                    {c.currentCtc || "—"} Current → {c.expectedCtc || "—"} Expected
                  </span>
                </div>
              </div>

              <div className="p-4 bg-surface-2 border border-border rounded-xl space-y-1.5">
                <span className="text-[10px] font-bold text-text-faint uppercase block">Skills Matching</span>
                <p className="text-xs text-text font-medium leading-relaxed">{c.skills || "No skills logged."}</p>
              </div>

              {/* Resume download indicator */}
              <div className="flex items-center justify-between p-3 border border-border rounded-xl bg-surface">
                <div className="flex items-center gap-2">
                  <FileText className="w-4 h-4 text-text-faint" />
                  <span className="text-xs font-bold text-text">Candidate Résumé</span>
                </div>
                {c.resumePresent ? (
                  <button
                    onClick={() => downloadResume(c.id).catch((e) => toast(e.message, "err"))}
                    className="btn btn-sm btn-ghost hover:bg-surface-2 text-primary font-bold text-xs flex items-center gap-1"
                  >
                    <Download className="w-3.5 h-3.5" />
                    <span>Download</span>
                  </button>
                ) : (
                  <span className="text-xs text-text-faint">No résumé uploaded</span>
                )}
              </div>

              {/* Freelancer Logistics & Remote Readiness Card */}
              {c.logistics && (
                <div className="p-4 bg-surface-2 border border-border rounded-xl space-y-2.5">
                  <div className="flex items-center justify-between">
                    <span className="text-[10px] font-bold text-text-faint uppercase block">Freelancer Logistics & Readiness</span>
                    {c.logistics_submitted_at && (
                      <span className="text-[10px] text-text-muted">Submitted {fmtDateTime(c.logistics_submitted_at)}</span>
                    )}
                  </div>
                  <div className="grid grid-cols-2 gap-2 text-xs">
                    <div><span className="text-text-faint">Engagement:</span> <span className="font-semibold text-text">{c.logistics.engagement_type === "full_time" ? "Full-time" : "Freelance"}</span></div>
                    <div><span className="text-text-faint">Availability:</span> <span className="font-semibold text-text">{c.logistics.availability_hours_per_week} hrs/wk</span></div>
                    <div><span className="text-text-faint">Work Mode:</span> <span className="font-semibold text-text">{c.logistics.work_mode}</span></div>
                    <div><span className="text-text-faint">Laptop Available:</span> <span className="font-semibold text-text">{c.logistics.has_laptop ? "Yes" : "No"}</span></div>
                    {c.logistics.wifi_bandwidth_mbps != null && (
                      <div><span className="text-text-faint">WiFi Bandwidth:</span> <span className="font-semibold text-text">{c.logistics.wifi_bandwidth_mbps} Mbps</span></div>
                    )}
                    {c.logistics.power_backup_available != null && (
                      <div><span className="text-text-faint">Power Backup:</span> <span className="font-semibold text-text">{c.logistics.power_backup_available ? "Yes" : "No"}</span></div>
                    )}
                    {c.logistics.dedicated_workspace != null && (
                      <div><span className="text-text-faint">Workspace:</span> <span className="font-semibold text-text">{c.logistics.dedicated_workspace ? "Dedicated" : "Shared"}</span></div>
                    )}
                    {(c.logistics.laptop_ram_gb || c.logistics.laptop_os) && (
                      <div><span className="text-text-faint">Laptop Specs:</span> <span className="font-semibold text-text">{[c.logistics.laptop_ram_gb ? `${c.logistics.laptop_ram_gb} GB RAM` : null, c.logistics.laptop_os].filter(Boolean).join(" · ")}</span></div>
                    )}
                  </div>
                  {c.logistics.notes && (
                    <div className="text-xs text-text-muted pt-1 border-t border-border/40">
                      <span className="text-text-faint">Notes:</span> {c.logistics.notes}
                    </div>
                  )}
                  {c.jd_confirmed_at && (
                    <div className="text-[11px] text-emerald-600 dark:text-emerald-400 font-semibold pt-1 border-t border-border/50 flex items-center gap-1.5">
                      <span>✓ JD / Engagement Confirmed</span>
                      <span className="text-[10px] text-text-faint font-normal">({fmtDateTime(c.jd_confirmed_at)})</span>
                    </div>
                  )}
                </div>
              )}
            </div>
          )}

          {activeTab === "offers" && (
            <div className="space-y-4">
              <JavaOffersSection candidateId={c.id} client={c.client} applicationId={applicationId} candidate={c} />
            </div>
          )}

          {activeTab === "timeline" && (
            <div className="space-y-4">
              <div className="flex items-center justify-between">
                <div>
                  <h4 className="text-xs font-bold text-text-muted uppercase">Audit Log & Recruitment Moves</h4>
                  <p className="text-[11px] text-text-faint mt-0.5">
                    Stage transitions and recruitment history for this application.
                  </p>
                </div>
              </div>

              {!applicationId ? (
                <div className="p-4 bg-surface-2 border border-border rounded-xl space-y-1.5">
                  <p className="muted text-xs">
                    Not migrated yet — activity is recorded per application, and this view
                    does not know which application to show.
                  </p>
                  <p className="text-[11px] text-text-faint">
                    Select a specific application from the candidates list to view its audit timeline.
                  </p>
                </div>
              ) : timelineLoading ? (
                <div className="py-8">
                  <CenterLoad />
                </div>
              ) : timelineError ? (
                <div className="p-3 bg-rose-50 border border-rose-200 rounded-xl text-xs text-rose-700">
                  {timelineError}
                </div>
              ) : (
                <div className="pt-2">
                  <CandidateTimeline
                    events={timeline.map((entry) => {
                      const from = entry.fromStatus ? entry.fromStatus.replace(/_/g, " ") : null;
                      const to = entry.toStatus ? entry.toStatus.replace(/_/g, " ") : (entry.action || "Status Updated");
                      const isInterview = (entry.toStatus || "").includes("INTERVIEW") || (entry.action || "").includes("interview");
                      const isOffer = (entry.toStatus || "").includes("OFFER") || (entry.action || "").includes("offer");
                      const actorParts = [];
                      if (entry.actorRole) actorParts.push(entry.actorRole.toLowerCase());
                      if (entry.actorUserId) actorParts.push(`(#${entry.actorUserId})`);

                      return {
                        title: from ? `${from} → ${to}` : to,
                        status: to,
                        timestamp: entry.createdAt,
                        date: entry.createdAt,
                        note: entry.reason,
                        actor: actorParts.length ? actorParts.join(" ") : null,
                        type: isInterview ? "interview" : isOffer ? "offer" : "status",
                      };
                    })}
                  />
                </div>
              )}
            </div>
          )}

          {activeTab === "interviews" && (
            <div className="space-y-4">
              <div className="flex items-center justify-between">
                <div>
                  <h4 className="text-xs font-bold text-text-muted uppercase">Interviews & Reviews</h4>
                  <p className="text-[11px] text-text-faint mt-0.5">
                    Scheduled assessment rounds, meeting links, and interviewer scorecards.
                  </p>
                </div>
              </div>

              {!applicationId ? (
                <div className="p-4 bg-surface border border-border rounded-xl text-center space-y-2">
                  <p className="text-xs text-text-muted">Interview stage is tracked on each application in the Candidates list.</p>
                  <p className="text-[11px] text-text-faint leading-normal">
                    View scheduled interviews or update candidate status in the main workspace tables. Recruiter screening comments can be updated directly from the Candidates overview screen.
                  </p>
                </div>
              ) : interviewsLoading ? (
                <div className="py-8">
                  <CenterLoad />
                </div>
              ) : interviewsError ? (
                <div className="p-3 bg-rose-50 border border-rose-200 rounded-xl text-xs text-rose-700">
                  {interviewsError}
                </div>
              ) : interviews.length === 0 ? (
                <div className="p-6 bg-surface border border-border rounded-xl text-center space-y-1.5">
                  <p className="text-xs font-bold text-text-muted">No interviews scheduled yet</p>
                  <p className="text-[11px] text-text-faint">
                    No rounds scheduled for this application. Schedule an interview from the Calendar or Candidates table.
                  </p>
                </div>
              ) : (
                <div className="space-y-3">
                  {interviews.map((iv) => {
                    const start = toProjectDateTime(iv.scheduledAt);
                    const end = toProjectDateTime(iv.endAt);
                    const timeLabel = start.time ? (end.time ? `${start.time} – ${end.time}` : start.time) : "";
                    const scheduleLabel = start.date ? `${fmtDate(start.date)}${timeLabel ? ` · ${timeLabel}` : ""}` : (iv.scheduledAt ? fmtDateTime(iv.scheduledAt) : "Date TBD");
                    const attendeeEmails = (iv.attendees || []).map((a) => a.email || a).filter(Boolean);

                    const statusColor = iv.status === "SCHEDULED" ? "blue" : iv.status === "COMPLETED" ? "green" : iv.status === "CANCELLED" ? "red" : "gray";
                    const recColor = iv.feedbackRecommendation === "STRONG_HIRE" || iv.feedbackRecommendation === "HIRE" ? "green" : iv.feedbackRecommendation === "NO_HIRE" ? "red" : "gray";

                    return (
                      <div key={iv.id} className="p-4 rounded-xl border border-border bg-surface-2 space-y-3">
                        <div className="flex items-center justify-between">
                          <div>
                            <span className="text-sm font-bold text-text">
                              {iv.round || "Interview Round"}
                            </span>
                            {iv.subject && iv.subject !== iv.round && (
                              <p className="text-[11.5px] text-text-muted mt-0.5">{iv.subject}</p>
                            )}
                          </div>
                          <div className="flex items-center gap-1.5">
                            <Badge text={iv.status === "SCHEDULED" ? "Scheduled" : iv.status === "COMPLETED" ? "Completed" : iv.status === "CANCELLED" ? "Cancelled" : (iv.status || "Scheduled")} color={statusColor} />
                            {iv.mode && (
                              <Badge text={iv.mode === "ONLINE" ? "Online" : "Offline"} color={iv.mode === "ONLINE" ? "indigo" : "amber"} />
                            )}
                          </div>
                        </div>

                        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-text-muted">
                          <span className="flex items-center gap-1">
                            <Calendar className="w-3.5 h-3.5 text-text-faint" />
                            {scheduleLabel}
                          </span>
                          {iv.mode === "ONLINE" && iv.joinUrl && (
                            <a
                              href={iv.joinUrl}
                              target="_blank"
                              rel="noopener noreferrer"
                              className="text-primary hover:underline font-medium flex items-center gap-1"
                            >
                              <Video className="w-3.5 h-3.5" />
                              Join Meeting
                              <ExternalLink className="w-3 h-3" />
                            </a>
                          )}
                          {iv.mode === "OFFLINE" && iv.location && (
                            <span className="flex items-center gap-1">
                              <MapPin className="w-3.5 h-3.5 text-text-faint" />
                              {iv.location}
                            </span>
                          )}
                        </div>

                        {attendeeEmails.length > 0 && (
                          <div className="text-[11.5px] text-text-faint flex items-center gap-1.5 pt-0.5">
                            <Users className="w-3.5 h-3.5" />
                            <span>Interviewers: {attendeeEmails.join(", ")}</span>
                          </div>
                        )}

                        {iv.instructions && (
                          <div className="p-2 border-l-2 border-border bg-surface rounded text-xs text-text-muted">
                            {iv.instructions}
                          </div>
                        )}

                        {iv.cancellationReason && (
                          <div className="text-xs text-danger font-medium">
                            Cancellation reason: {iv.cancellationReason}
                          </div>
                        )}

                        {iv.hasFeedback && (
                          <div className="pt-1.5 flex items-center gap-2 border-t border-border/50">
                            <span className="text-xs text-text-muted font-medium">Scorecard:</span>
                            <Badge
                              text={iv.feedbackRecommendation ? iv.feedbackRecommendation.replace(/_/g, " ") : "Feedback Submitted"}
                              color={recColor}
                            />
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          )}
        </div>

        {/* Footer */}
        <div className="modal-foot flex-none border-t border-border bg-surface-2 px-5 py-3">
          <button className="btn btn-ghost hover:bg-surface px-4 text-xs font-bold" onClick={onClose}>
            Close Detail Panel
          </button>
        </div>
      </div>
    </>
  );
}
