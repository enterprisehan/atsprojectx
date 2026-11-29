import React, { useState, useEffect } from "react";
import { useParams, useNavigate, Link } from "react-router-dom";
import { useAuth } from "../state/AuthContext.jsx";
import { useTheme } from "../state/ThemeContext.jsx";
import { useAsync } from "../hooks/useAsync.js";
import { api, unwrap } from "../lib/api.js";
import { getMyOffersForApplication, getMyOfferForApplication, respondToMyOffer, isOfferPastExpiry } from "../lib/offerApi.js";
import { getMyRateCardsForApplication, respondToMyRateCard } from "../lib/rateCardApi.js";
import { getMyInterviewsForApplication } from "../lib/interviewApi.js";
import { recordRateCardDecisionNotification, recordOfferDecisionNotification, recordJdDecisionNotification } from "../lib/notificationStore.js";
import { isRejected } from "../lib/statusCatalog.js";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { Button } from "../components/ui/Button.jsx";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";
import {
  ArrowLeft,
  LogOut,
  User,
  FileText,
  MapPin,
  Sun,
  Moon,
  Star,
  Briefcase,
  Clock,
  Sparkles,
  CheckCircle2,
  XCircle,
  Building2,
  AlertCircle,
  Calendar,
  Check,
  ShieldCheck,
  Award,
  Video,
  ChevronRight,
  Info,
  Lock,
  ExternalLink,
  ChevronDown,
  HelpCircle,
  Compass,
  ArrowRight,
  ArrowUpRight,
  Copy,
  Download,
  Timer,
  FileCheck2,
  Users,
  BadgeCheck,
  Sparkle,
  Layers,
  FileSignature,
  FileSpreadsheet,
  Mail,
  FileCheck
} from "lucide-react";
import logo from "../assets/logo.png";
import EngagementDetails from "../components/requirements/EngagementDetails.jsx";

const CHECKLIST_KEYS = [
  "location",
  "experience",
  "shift",
  "skills",
  "description"
];

// Actual 6-stage recruitment pipeline matching backend ApplicationStatus & CandidateStatusMapper
const STAGES = [
  {
    id: 1,
    step: "01",
    title: "Job Specifications",
    shortLabel: "JD Review",
    tagline: "Role Criteria & Consent",
    icon: FileText
  },
  {
    id: 2,
    step: "02",
    title: "Profile Screening",
    shortLabel: "Screening",
    tagline: "Resume & Eligibility Match",
    icon: User
  },
  {
    id: 3,
    step: "03",
    title: "Technical Evaluation",
    shortLabel: "Interviews",
    tagline: "L1/L2 Technical Assessment",
    icon: Video
  },
  {
    id: 4,
    step: "04",
    title: "Leadership & HR Round",
    shortLabel: "Final Review",
    tagline: "Managerial & Fitment Review",
    icon: Users
  },
  {
    id: 5,
    step: "05",
    title: "Official Job Offer",
    shortLabel: "Job Offer",
    tagline: "Compensation & Formal Letter",
    icon: Award
  },
  {
    id: 6,
    step: "06",
    title: "Confirmed & Selected",
    shortLabel: "Confirmed",
    tagline: "Selection & Onboarding",
    icon: Sparkles
  }
];

function formatCurrency(salary, currency = "INR") {
  if (!salary) return "Competitive";
  const num = Number(salary);
  if (isNaN(num)) return `${salary} ${currency}`;
  return `${currency === "INR" ? "₹" : currency + " "}${num.toLocaleString("en-IN")}`;
}

function formatInterviewDateTime(scheduledAt, endAt) {
  if (!scheduledAt) return { dateStr: "TBD", timeStr: "TBD", durationStr: "" };
  try {
    const start = new Date(scheduledAt);
    const end = endAt ? new Date(endAt) : null;

    const dateStr = start.toLocaleDateString(undefined, {
      weekday: "short",
      year: "numeric",
      month: "short",
      day: "numeric",
      timeZone: "Asia/Kolkata"
    });

    const timeStartStr = start.toLocaleTimeString(undefined, {
      hour: "2-digit",
      minute: "2-digit",
      hour12: true,
      timeZone: "Asia/Kolkata"
    });

    let timeStr = timeStartStr;
    let durationStr = "";

    if (end && !isNaN(end.getTime())) {
      const timeEndStr = end.toLocaleTimeString(undefined, {
        hour: "2-digit",
        minute: "2-digit",
        hour12: true,
        timeZone: "Asia/Kolkata"
      });
      timeStr = `${timeStartStr} – ${timeEndStr}`;
      const diffMins = Math.round((end.getTime() - start.getTime()) / 60000);
      if (diffMins > 0) {
        durationStr = `${diffMins} mins`;
      }
    }

    return { dateStr, timeStr, durationStr };
  } catch {
    return { dateStr: "Scheduled", timeStr: "", durationStr: "" };
  }
}

function getMeetingProviderInfo(url) {
  if (!url) {
    return {
      name: "Video Conference",
      tag: "Online Call",
      pillBg: "bg-indigo-50/80 text-indigo-700 border-indigo-200/80"
    };
  }
  const lower = url.toLowerCase();
  if (lower.includes("meet.google.com")) {
    return {
      name: "Google Meet",
      tag: "Google Meet",
      pillBg: "bg-emerald-50 text-emerald-700 border-emerald-200"
    };
  }
  if (lower.includes("teams.microsoft.com") || lower.includes("teams.live.com")) {
    return {
      name: "Microsoft Teams",
      tag: "MS Teams",
      pillBg: "bg-blue-50 text-blue-700 border-blue-200"
    };
  }
  if (lower.includes("zoom.us")) {
    return {
      name: "Zoom Meeting",
      tag: "Zoom Call",
      pillBg: "bg-sky-50 text-sky-700 border-sky-200"
    };
  }
  if (lower.includes("webex.com")) {
    return {
      name: "Cisco Webex",
      tag: "Webex",
      pillBg: "bg-teal-50 text-teal-700 border-teal-200"
    };
  }
  return {
    name: "Virtual Conference Room",
    tag: "Video Meeting",
    pillBg: "bg-indigo-50 text-indigo-700 border-indigo-200"
  };
}

export function isHrOrManagerialInterview(iv) {
  if (!iv) return false;
  const round = (iv.round || "").toLowerCase();
  const subject = (iv.subject || "").toLowerCase();
  const notes = (iv.instructions || iv.notes || "").toLowerCase();

  return (
    round === "hr" ||
    round.includes("hr") ||
    round.includes("manager") ||
    round.includes("final") ||
    round.includes("leadership") ||
    round.includes("fitment") ||
    round.includes("culture") ||
    subject.includes("hr") ||
    subject.includes("manager") ||
    subject.includes("leadership") ||
    subject.includes("fitment") ||
    subject.includes("culture") ||
    subject.includes("final") ||
    notes.includes("managerial") ||
    notes.includes("hr round") ||
    notes.includes("leadership")
  );
}

export function isTechnicalInterview(iv) {
  return !isHrOrManagerialInterview(iv);
}

function InterviewCard({ iv, refCode, copiedInterviewId, handleCopyLink }) {
  const dt = formatInterviewDateTime(iv.scheduledAt, iv.endAt);
  const isCancelled = iv.status === "CANCELLED";
  const isOnline = iv.mode === "ONLINE";

  return (
    <div
      key={iv.id}
      className={`rounded-2xl border bg-surface p-5 sm:p-6 shadow-xs space-y-5 transition-all ${
        isCancelled ? "border-border opacity-80" : "border-indigo-100 ring-1 ring-indigo-500/10"
      }`}
    >
      {/* Interview Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-3.5 border-b border-border">
        <div className="flex items-center gap-3">
          <div
            className={`w-10 h-10 rounded-xl flex items-center justify-center font-bold shadow-xs text-white ${
              isCancelled
                ? "bg-border-strong"
                : isOnline
                ? "bg-gradient-to-br from-blue-600 to-indigo-600 shadow-blue-500/20"
                : "bg-gradient-to-br from-emerald-600 to-teal-700 shadow-emerald-500/20"
            }`}
          >
            {isOnline ? <Video className="w-5 h-5" /> : <MapPin className="w-5 h-5" />}
          </div>
          <div>
            <div className="flex items-center gap-2">
              <h2 className="text-sm font-bold text-text">
                {iv.subject || `${iv.round || "Interview"} Round`}
              </h2>
              <span className="text-[11px] font-semibold text-indigo-700 bg-indigo-50 border border-indigo-200/60 px-2 py-0.5 rounded-md">
                {iv.round || "Interview"}
              </span>
            </div>
            <p className="text-xs text-text-muted mt-0.5">
              Requisition: <span className="font-mono font-medium text-text">{refCode}</span>
            </p>
          </div>
        </div>

        <div className="flex items-center gap-2 self-start sm:self-center">
          <span
            className={`text-xs font-bold px-3 py-1 rounded-full border ${
              isCancelled
                ? "bg-rose-50 text-rose-700 border-rose-200"
                : "bg-emerald-50 text-emerald-700 border-emerald-200"
            }`}
          >
            {isCancelled ? "Cancelled" : "Scheduled"}
          </span>
        </div>
      </div>

      {/* Date, Time & Mode Grid */}
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5">
        <div className="bg-surface-2 border border-border rounded-xl p-4 space-y-1">
          <div className="flex items-center gap-1.5 text-text-faint">
            <Calendar className="w-3.5 h-3.5 text-indigo-600" />
            <p className="text-[10px] font-bold uppercase tracking-wider">
              Scheduled Date
            </p>
          </div>
          <p className="text-xs font-bold text-text mt-1">{dt.dateStr}</p>
          <p className="text-[11px] text-text-muted">Asia/Kolkata (IST)</p>
        </div>

        <div className="bg-surface-2 border border-border rounded-xl p-4 space-y-1">
          <div className="flex items-center gap-1.5 text-text-faint">
            <Clock className="w-3.5 h-3.5 text-indigo-600" />
            <p className="text-[10px] font-bold uppercase tracking-wider">
              Meeting Time
            </p>
          </div>
          <p className="text-xs font-bold text-text mt-1">{dt.timeStr}</p>
          {dt.durationStr && (
            <p className="text-[11px] text-indigo-600 font-semibold">{dt.durationStr} duration</p>
          )}
        </div>

        <div className="bg-surface-2 border border-border rounded-xl p-4 space-y-1">
          <div className="flex items-center gap-1.5 text-text-faint">
            {isOnline ? (
              <Video className="w-3.5 h-3.5 text-indigo-600" />
            ) : (
              <MapPin className="w-3.5 h-3.5 text-indigo-600" />
            )}
            <p className="text-[10px] font-bold uppercase tracking-wider">
              Interview Mode
            </p>
          </div>
          <p className="text-xs font-bold text-text mt-1">
            {isOnline ? "Online Video Call" : "In-Person Meeting"}
          </p>
          <p className="text-[11px] text-text-muted">
            {isOnline ? "Virtual Conference" : iv.location || "Office Venue"}
          </p>
        </div>
      </div>

      {/* Online Meeting Join Banner / Action */}
      {isOnline && !isCancelled && (
        iv.joinUrl ? (() => {
          const provider = getMeetingProviderInfo(iv.joinUrl);
          const isCopied = copiedInterviewId === iv.id;
          return (
            <div className="relative overflow-hidden rounded-2xl border border-indigo-100 bg-gradient-to-br from-white via-indigo-50/40 to-blue-50/30 p-4 sm:p-5 shadow-sm shadow-indigo-100/40">
              {/* Ambient decorative background glow */}
              <div className="absolute top-0 right-0 w-36 h-36 bg-gradient-to-br from-indigo-200/20 to-blue-200/0 rounded-full blur-2xl pointer-events-none" />

              <div className="relative flex flex-col md:flex-row md:items-center justify-between gap-4">
                {/* Left: Provider branding & live status */}
                <div className="flex items-start gap-3.5 min-w-0">
                  <div className="relative w-11 h-11 rounded-xl bg-gradient-to-br from-indigo-600 via-indigo-700 to-blue-600 text-white flex items-center justify-center shrink-0 shadow-md shadow-indigo-500/20">
                    <Video className="w-5 h-5" />
                    {/* Pulsing live beacon dot */}
                    <span className="absolute -top-1 -right-1 flex h-3 w-3">
                      <span className="animate-ping absolute inline-flex h-full w-full rounded-full bg-emerald-400 opacity-75"></span>
                      <span className="relative inline-flex rounded-full h-3 w-3 bg-emerald-500 border-2 border-white"></span>
                    </span>
                  </div>

                  <div className="space-y-1.5 min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <h4 className="text-xs font-bold text-text tracking-tight">
                        Virtual Interview Session
                      </h4>
                      <span className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[10px] font-semibold border ${provider.pillBg}`}>
                        <Sparkles className="w-2.5 h-2.5" />
                        {provider.tag}
                      </span>
                    </div>

                    {/* Truncated link & fast-copy widget */}
                    <div className="flex flex-wrap items-center gap-2 max-w-full">
                      <div className="flex items-center gap-1.5 px-2.5 py-1 rounded-lg bg-surface/90 border border-border text-[11px] font-mono text-text-muted shadow-2xs truncate max-w-[280px] sm:max-w-md">
                        <ShieldCheck className="w-3.5 h-3.5 text-emerald-600 shrink-0" />
                        <span className="truncate">{iv.joinUrl}</span>
                      </div>

                      <button
                        type="button"
                        onClick={() => handleCopyLink(iv.id, iv.joinUrl)}
                        title="Copy meeting link to clipboard"
                        className={`inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-[11px] font-semibold border transition-all cursor-pointer shrink-0 ${
                          isCopied
                            ? "bg-emerald-50 text-emerald-700 border-emerald-300 shadow-2xs"
                            : "bg-surface text-text border-border hover:bg-surface-2 hover:text-text hover:border-border-strong shadow-2xs"
                        }`}
                      >
                        {isCopied ? (
                          <>
                            <Check className="w-3 h-3 text-emerald-600" />
                            <span>Copied!</span>
                          </>
                        ) : (
                          <>
                            <Copy className="w-3 h-3 text-text-muted" />
                            <span className="hidden sm:inline">Copy Link</span>
                          </>
                        )}
                      </button>
                    </div>
                  </div>
                </div>

                {/* Right: Flagship Join Meeting CTA */}
                <div className="flex items-center gap-2 shrink-0 pt-1 md:pt-0">
                  <a
                    href={iv.joinUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    style={{ color: "#ffffff" }}
                    className="group relative w-full sm:w-auto inline-flex items-center justify-center gap-2 px-5 py-2.5 rounded-xl font-bold text-xs !text-white text-white bg-gradient-to-r from-indigo-600 via-indigo-700 to-blue-600 hover:from-indigo-500 hover:to-blue-500 shadow-md shadow-indigo-500/30 hover:shadow-lg hover:shadow-indigo-500/40 hover:-translate-y-0.5 active:translate-y-0 active:scale-[0.98] transition-all duration-200 cursor-pointer"
                  >
                    <Video className="w-4 h-4 !text-white text-white shrink-0" style={{ color: "#ffffff" }} />
                    <span className="!text-white text-white font-bold tracking-wide" style={{ color: "#ffffff" }}>Join Meeting</span>
                    <ArrowUpRight className="w-4 h-4 !text-white text-white group-hover:translate-x-0.5 group-hover:-translate-y-0.5 transition-transform duration-200 shrink-0" style={{ color: "#ffffff" }} />
                  </a>
                </div>
              </div>
            </div>
          );
        })() : (
          <div className="p-4 rounded-2xl bg-indigo-50/40 border border-indigo-100 text-xs text-indigo-950 flex items-start gap-3">
            <div className="w-8 h-8 rounded-lg bg-indigo-100/80 text-indigo-600 flex items-center justify-center shrink-0 mt-0.5">
              <Video className="w-4 h-4" />
            </div>
            <div>
              <p className="font-bold text-indigo-950 text-xs">Video Conference Link Pending</p>
              <p className="text-indigo-800/80 text-[11px] mt-0.5 leading-relaxed">
                Your interviewer or hiring manager will attach the meeting URL prior to the session. You will also receive an invitation on your registered email.
              </p>
            </div>
          </div>
        )
      )}

      {/* Offline Location details */}
      {!isOnline && !isCancelled && (
        <div className="p-3.5 rounded-xl bg-surface-2 border border-border text-xs text-text flex items-start gap-2.5">
          <MapPin className="w-4 h-4 text-indigo-600 shrink-0 mt-0.5" />
          <div>
            <p className="font-bold text-text">Meeting Venue / Address</p>
            <p className="text-text-muted mt-0.5">{iv.location || "Office address will be confirmed by your recruiter."}</p>
          </div>
        </div>
      )}

      {/* Instructions from Recruiter */}
      {iv.instructions && (
        <div className="p-3.5 rounded-xl bg-blue-50/60 border border-blue-100 text-xs text-blue-950 space-y-1">
          <p className="font-bold text-blue-900 flex items-center gap-1.5">
            <FileText className="w-3.5 h-3.5 text-blue-600" />
            Interview Instructions & Preparation Notes
          </p>
          <p className="text-text leading-relaxed whitespace-pre-wrap">
            {iv.instructions}
          </p>
        </div>
      )}

      {/* Cancellation notice */}
      {isCancelled && (
        <div className="p-3.5 rounded-xl bg-rose-50 border border-rose-200 text-xs text-rose-900 flex items-start gap-2.5">
          <AlertCircle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
          <div>
            <p className="font-bold text-rose-950">Interview Cancelled</p>
            <p className="text-rose-800 text-[11px] mt-0.5">
              {iv.cancellationReason
                ? `Reason: "${iv.cancellationReason}"`
                : "This interview round was cancelled or rescheduled. Your recruiter will coordinate the next steps."}
            </p>
          </div>
        </div>
      )}
    </div>
  );
}

export default function CandidateApplicationDetail() {
  const { id } = useParams();
  const navigate = useNavigate();
  const { user, logout } = useAuth();

  const { data: pageData, loading, error, reload } = useAsync(async () => {
    const [appRes, offersRes, rateCardsRes, interviewRes] = await Promise.allSettled([
      api.get(`/applications/my-applications/${id}`).then(unwrap),
      getMyOffersForApplication(id),
      getMyRateCardsForApplication(id),
      getMyInterviewsForApplication(id)
    ]);
    const app = appRes.status === "fulfilled" ? appRes.value : null;
    const offers = offersRes.status === "fulfilled" && Array.isArray(offersRes.value) ? offersRes.value : [];
    const offer = offers[0] || null;
    const rateCards = rateCardsRes.status === "fulfilled" && Array.isArray(rateCardsRes.value) ? rateCardsRes.value : [];
    const interviews = interviewRes.status === "fulfilled" && Array.isArray(interviewRes.value) ? interviewRes.value : [];
    if (!app) throw appRes.reason || new Error("Application not found");
    return { application: app, offer, offers, rateCards, interviews };
  }, [id]);

  const [localOffer, setLocalOffer] = useState(null);
  const [localOffers, setLocalOffers] = useState([]);
  const [localRateCards, setLocalRateCards] = useState([]);
  const [localApplication, setLocalApplication] = useState(null);
  const [localInterviews, setLocalInterviews] = useState([]);
  const [rateCardComments, setRateCardComments] = useState("");
  const [rateCardSubmitting, setRateCardSubmitting] = useState(false);
  const [rateCardSubmitError, setRateCardSubmitError] = useState(null);
  const [revisingRateCardMode, setRevisingRateCardMode] = useState(false);
  const [copiedInterviewId, setCopiedInterviewId] = useState(null);

  const handleCopyLink = (interviewId, url) => {
    if (navigator?.clipboard?.writeText) {
      navigator.clipboard.writeText(url);
      setCopiedInterviewId(interviewId);
      setTimeout(() => {
        setCopiedInterviewId(null);
      }, 2500);
    }
  };

  useEffect(() => {
    if (pageData?.offers !== undefined) setLocalOffers(pageData.offers);
    else if (pageData?.offer !== undefined) setLocalOffers(pageData.offer ? [pageData.offer] : []);
    if (pageData?.rateCards !== undefined) setLocalRateCards(pageData.rateCards);
    if (pageData?.offer !== undefined) setLocalOffer(pageData.offer);
    if (pageData?.application !== undefined) setLocalApplication(pageData.application);
    if (pageData?.interviews !== undefined) setLocalInterviews(pageData.interviews);
  }, [pageData]);

  const application = localApplication || pageData?.application;
  const offer = localOffer !== null ? localOffer : (pageData?.offer || null);
  const rawOffers = localOffers.length > 0 ? localOffers : (pageData?.offers || (offer ? [offer] : []));
  const sortedOffers = [...rawOffers].sort((a, b) => {
    const timeA = a?.createdAt ? new Date(a.createdAt).getTime() : 0;
    const timeB = b?.createdAt ? new Date(b.createdAt).getTime() : 0;
    return timeB - timeA;
  });
  const rateCards = localRateCards.length > 0 ? localRateCards : (pageData?.rateCards || []);
  const rateCard = rateCards[0] || null;
  const isFreelancer =
    rateCards.length > 0 ||
    application?.employmentType === "FREELANCER" ||
    application?.jobEmploymentType === "FREELANCER" ||
    application?.jobType === "FREELANCER";
  const interviews = localInterviews.length > 0 ? localInterviews : (pageData?.interviews || []);
  const technicalInterviews = interviews.filter(isTechnicalInterview);
  const finalReviewInterviews = interviews.filter(isHrOrManagerialInterview);

  // Checklist for JD review
  const [checkedItems, setCheckedItems] = useState({
    location: true,
    experience: true,
    shift: true,
    skills: true,
    description: true
  });
  const [decliningMode, setDecliningMode] = useState(false);
  const [comments, setComments] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState(null);
  const [successMessage, setSuccessMessage] = useState(null);

  // Offer decision states
  const [decliningOfferMode, setDecliningOfferMode] = useState(false);
  const [offerComments, setOfferComments] = useState("");
  const [offerSubmitting, setOfferSubmitting] = useState(false);
  const [offerSubmitError, setOfferSubmitError] = useState(null);

  // Determine stage progression
  const isJdShared = Boolean(application?.awaitingConfirmation || application?.status === "ACTION_REQUIRED");
  const isJdDeclined = (application?.status === "APPLICATION_CLOSED" || application?.status === "JD_DECLINED") && !application?.pendingOffer && !offer;
  const isJdConfirmed = !isJdShared && !isJdDeclined;
  const isClosedOrRejected =
    application?.status === "NOT_SELECTED" ||
    application?.status === "APPLICATION_CLOSED" ||
    Boolean(application?.status && isRejected(application.status));

  const getComputedStageIndex = () => {
    if (!application) return 1;
    if (
      application.status === "SELECTED" ||
      application.status === "HIRED" ||
      application.status === "JOINED" ||
      application.status === "CONFIRMED" ||
      application.status === "ONBOARDING" ||
      application.status === "RATE_CARD_ACCEPTED" ||
      (offer && offer.status === "ACCEPTED") ||
      (rateCard && rateCard.status === "ACCEPTED")
    ) {
      return 6;
    }
    if (
      offer ||
      rateCard ||
      application.status === "OFFER_EXTENDED" ||
      application.status === "RATE_CARD_SENT" ||
      application.status === "OFFER_ACCEPTED" ||
      application.status === "OFFER_DECLINED" ||
      application.status === "OFFER_DISCUSSION" ||
      application.pendingOffer
    ) {
      return 5;
    }
    if (
      application.status === "FINAL_REVIEW" ||
      application.status === "HR_ROUND" ||
      application.status === "MANAGERIAL_ROUND" ||
      application.status === "NEGOTIATION"
    ) {
      return 4;
    }
    if (
      application.status === "INTERVIEW" ||
      application.status === "INTERVIEW_SCHEDULED" ||
      application.status === "INTERVIEWED" ||
      application.status === "L1_SCHEDULE" ||
      application.status === "L2_SCHEDULE"
    ) {
      return 3;
    }
    if (
      application.status === "SHORTLISTED" ||
      application.status === "UNDER_REVIEW" ||
      application.status === "SCREENING"
    ) {
      return isJdShared ? 1 : 2;
    }
    if (application.status === "NOT_SELECTED" || isRejected(application.status)) {
      if (
        application.status === "L1_REJECTED" ||
        application.status === "L2_REJECTED" ||
        (application.interviews && application.interviews.length > 0)
      ) {
        return 3;
      }
      if (
        application.status === "OFFER_REJECTED" ||
        application.status === "OFFER_DECLINED" ||
        application.status === "OFFERED_DECLINED"
      ) {
        return 5;
      }
      if (application.status === "SCREEN_REJECTED" || isJdConfirmed) {
        return 2;
      }
      return 1;
    }
    if (application.status === "APPLICATION_CLOSED") {
      if (offer || application.pendingOffer) return 5;
      if (isJdDeclined) return 1;
      return 2;
    }
    return isJdShared ? 1 : 2;
  };

  const currentStageIndex = getComputedStageIndex();
  const [selectedStep, setSelectedStep] = useState(null);
  const activeStep = selectedStep !== null ? selectedStep : currentStageIndex;

  useEffect(() => {
    setSelectedStep(null);
  }, [id]);

  const candidateName = application?.candidateName || user?.name || user?.username || "Candidate";

  const toggleCheckItem = (key) => {
    setCheckedItems((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const selectedCount = CHECKLIST_KEYS.filter((k) => checkedItems[k]).length;
  const allChecked = selectedCount === CHECKLIST_KEYS.length;

  const toggleSelectAll = () => {
    const nextState = !allChecked;
    setCheckedItems({
      location: nextState,
      experience: nextState,
      shift: nextState,
      skills: nextState,
      description: nextState
    });
  };

  const handleRespond = async (agree) => {
    const trimmed = comments.trim();
    if (!agree && !trimmed) {
      setSubmitError("Please provide a brief reason so our recruitment team can note your feedback.");
      return;
    }

    setSubmitting(true);
    setSubmitError(null);

    try {
      await api.post(`/applications/my-applications/${id}/jd-confirmation`, {
        agree,
        comments: trimmed || undefined
      });
      setSuccessMessage(
        agree
          ? "Role confirmed successfully! Your application has been submitted to the hiring manager."
          : "Your response has been recorded. You have declined this opportunity."
      );
      setDecliningMode(false);
      recordJdDecisionNotification({
        candidateName: application?.candidateName || user?.name || "Candidate",
        candidateId: application?.candidateId,
        confirmed: agree,
        jobTitle: application?.jobTitle || "the role",
        comments: trimmed || undefined
      });
      if (application) {
        setLocalApplication({
          ...application,
          awaitingConfirmation: false,
          status: agree ? "SHORTLISTED" : "APPLICATION_CLOSED",
          statusLabel: agree ? "Shortlisted" : "Application Closed"
        });
      }
      await reload();
    } catch (err) {
      setSubmitError(err.message || "Failed to submit response. Please try again.");
    } finally {
      setSubmitting(false);
    }
  };

  const handleOfferDecision = async (decision) => {
    const trimmed = offerComments.trim();
    if (decision === "DECLINE" && !trimmed) {
      setOfferSubmitError("Please let us know why you are declining the offer.");
      return;
    }

    setOfferSubmitting(true);
    setOfferSubmitError(null);

    try {
      const updatedOffer = await respondToMyOffer(id, decision, trimmed);
      if (updatedOffer) {
        setLocalOffer(updatedOffer);
      } else if (offer) {
        setLocalOffer({ ...offer, status: decision === "ACCEPT" ? "ACCEPTED" : "DECLINED" });
      }
      if (application) {
        setLocalApplication({
          ...application,
          status: decision === "ACCEPT" ? "OFFER_ACCEPTED" : "APPLICATION_CLOSED",
          statusLabel: decision === "ACCEPT" ? "Offer Accepted" : "Application Closed"
        });
      }
      setSuccessMessage(
        decision === "ACCEPT"
          ? "🎉 Congratulations! You have accepted the official employment offer. Our onboarding team will contact you shortly."
          : "Offer response recorded. You have declined this offer."
      );
      try {
        recordOfferDecisionNotification({
          candidateName,
          candidateId: application?.candidateId,
          decision,
          jobTitle: offer?.jobTitle || application?.jobTitle,
          comments: trimmed,
        });
      } catch {}
      setDecliningOfferMode(false);
      await reload();
    } catch (err) {
      setOfferSubmitError(err.message || "Failed to submit offer response. Please try again.");
    } finally {
      setOfferSubmitting(false);
    }
  };

  const handleRateCardDecision = async (decision) => {
    const trimmed = rateCardComments.trim();
    if (decision === "REQUEST_REVISION" && !trimmed) {
      setRateCardSubmitError("Please describe what changes you are requesting.");
      return;
    }

    setRateCardSubmitting(true);
    setRateCardSubmitError(null);

    try {
      const updated = await respondToMyRateCard(id, decision, trimmed);
      if (updated) {
        setLocalRateCards([updated]);
      }
      setSuccessMessage(
        decision === "ACCEPT"
          ? "🎉 Congratulations! You have accepted the commercial terms and rate card. Our team will reach out with the agreement paperwork."
          : "Revision request submitted. The hiring team has been notified to update the rate card."
      );
      try {
        recordRateCardDecisionNotification({
          candidateName,
          candidateId: application?.candidateId,
          decision,
          role: rateCard?.role || application?.jobTitle,
          comments: trimmed,
        });
      } catch {}
      setRevisingRateCardMode(false);
      await reload();
    } catch (err) {
      setRateCardSubmitError(err.message || "Failed to submit response. Please try again.");
    } finally {
      setRateCardSubmitting(false);
    }
  };

  if (loading && !pageData) {
    return (
      <div className="min-h-screen bg-bg text-text flex flex-col font-sans">
        <Header candidateName={candidateName} email={user?.email} logout={logout} />
        <main className="max-w-6xl w-full mx-auto px-4 sm:px-6 py-8">
          <CardSkeleton />
        </main>
      </div>
    );
  }

  if (error || !application) {
    return (
      <div className="min-h-screen bg-bg text-text flex flex-col font-sans">
        <Header candidateName={candidateName} email={user?.email} logout={logout} />
        <main className="max-w-6xl w-full mx-auto px-4 sm:px-6 py-8 space-y-4">
          <Link
            to="/candidate/dashboard"
            className="inline-flex items-center gap-2 text-xs font-semibold text-text-muted hover:text-text"
          >
            <ArrowLeft className="w-4 h-4" /> Back to My Applications
          </Link>
          <ErrorBox err={error || new Error("Application not found")} onRetry={reload} />
        </main>
      </div>
    );
  }

  const refCode = application.jobId ? `ID_${application.jobId.slice(0, 8).toUpperCase()}` : "ID_SHARED";

  const skillList = application.skills
    ? application.skills.split(/[,;]/).map((s) => s.trim()).filter(Boolean)
    : [];

  const specs = [
    {
      key: "location",
      label: "Workplace & Mode",
      icon: MapPin,
      value: application.location || "As specified for role",
      help: "Location & reporting structure"
    },
    {
      key: "experience",
      label: "Experience Needed",
      icon: Briefcase,
      value: application.experience || "Relevant domain experience",
      help: "Expected track record & seniority"
    },
    // No compensation row: the internal salary budget is confidential and is
    // never sent to the portal, so there is no real figure to show here.
    {
      key: "shift",
      label: "Working Hours",
      icon: Clock,
      value: application.shift || "General Shift",
      help: "Operational timing schedule"
    }
  ];

  // Helper to compute realistic badge state for each stage
  const getStageBadgeInfo = (stage) => {
    const isPast = stage.id < currentStageIndex;
    const isCurrent = stage.id === currentStageIndex;
    const isFuture = stage.id > currentStageIndex;

    if (isFuture) {
      return { label: "Locked", type: "slate" };
    }

    if (stage.id === 1) {
      if (isJdShared) return { label: "Action Required", type: "amber" };
      if (isJdDeclined) return { label: "Declined", type: "rose" };
      if (isJdConfirmed || isPast || isCurrent) return { label: "Cleared", type: "emerald" };
      return { label: "Stage 01", type: "slate" };
    }

    if (stage.id === 2) {
      if (isPast) return { label: "Cleared", type: "emerald" };
      if (isCurrent) {
        if (application?.status === "NOT_SELECTED") {
          return { label: "Not Selected", type: "rose" };
        }
        return { label: "Under Review", type: "indigo" };
      }
      return { label: "Locked", type: "slate" };
    }

    if (stage.id === 3) {
      if (isPast) return { label: "Cleared", type: "emerald" };
      if (isCurrent) {
        if (application?.status === "NOT_SELECTED") {
          return { label: "Not Selected", type: "rose" };
        }
        return { label: "In Progress", type: "blue" };
      }
      return { label: "Locked", type: "slate" };
    }

    if (stage.id === 4) {
      if (isPast) return { label: "Cleared", type: "emerald" };
      if (isCurrent) {
        if (application?.status === "NOT_SELECTED") {
          return { label: "Not Selected", type: "rose" };
        }
        return { label: "Panel Review", type: "violet" };
      }
      return { label: "Locked", type: "slate" };
    }

    if (stage.id === 5) {
      if (isPast) {
        if (
          offer?.status === "ACCEPTED" ||
          rateCard?.status === "ACCEPTED" ||
          application?.status === "SELECTED" ||
          application?.status === "HIRED" ||
          application?.status === "JOINED" ||
          application?.status === "CONFIRMED" ||
          application?.status === "ONBOARDING"
        ) {
          return { label: "Accepted", type: "emerald" };
        }
        return { label: "Cleared", type: "emerald" };
      }
      if (offer?.status === "ACCEPTED" || rateCard?.status === "ACCEPTED") return { label: "Accepted", type: "emerald" };
      if (offer?.status === "DECLINED") return { label: "Declined", type: "rose" };
      if (rateCard?.status === "REVISION_REQUESTED") return { label: "Revision", type: "amber" };
      if (rateCard?.status === "DRAFT") return { label: "Drafting", type: "amber" };
      if (rateCard?.status === "SENT") return { label: "Awaiting Response", type: "indigo" };
      if (offer && isOfferPastExpiry(offer)) return { label: "Expired", type: "amber" };
      if (application?.status === "NOT_SELECTED") return { label: "Not Selected", type: "rose" };
      if (offer?.status === "PENDING" || isCurrent) return { label: isFreelancer ? "Rate Card" : "Extended", type: "indigo" };
      return { label: "Locked", type: "slate" };
    }

    if (stage.id === 6) {
      if (isCurrent || isPast) {
        return { label: "Confirmed", type: "emerald" };
      }
      return { label: "Locked", type: "slate" };
    }

    return { label: `Stage ${stage.step}`, type: "slate" };
  };

  return (
    <div className="min-h-screen bg-bg text-text flex flex-col font-sans antialiased selection:bg-indigo-500 selection:text-white">
      <Header candidateName={candidateName} email={user?.email} logout={logout} />

      <main className="flex-1 max-w-6xl w-full mx-auto px-4 sm:px-6 py-6 sm:py-8 space-y-6 pb-24">
        {/* Navigation Breadcrumb Bar */}
        <div className="flex items-center justify-between">
          <button
            type="button"
            onClick={() => navigate("/candidate/dashboard")}
            className="inline-flex items-center gap-2 px-3.5 py-1.5 rounded-xl text-xs font-semibold text-text-muted hover:text-text bg-surface hover:bg-surface-2 border border-border shadow-2xs transition-all cursor-pointer"
          >
            <ArrowLeft className="w-3.5 h-3.5" /> Back to My Applications
          </button>

          <div className="flex items-center gap-2 text-xs">
            <span className="text-text-faint font-medium">Requisition:</span>
            <span className="font-mono font-semibold text-text bg-surface px-2.5 py-1 rounded-lg border border-border shadow-2xs">
              {refCode}
            </span>
          </div>
        </div>

        {/* ═══════════════════════════════════════════════════════════
            FLAGSHIP HERO HEADER CARD
            ═══════════════════════════════════════════════════════════ */}
        <div className="relative rounded-2xl bg-surface border border-border p-6 sm:p-7 shadow-xs overflow-hidden">
          <div className="absolute top-0 right-0 w-96 h-96 bg-gradient-to-bl from-indigo-500/5 via-violet-500/5 to-transparent pointer-events-none rounded-full blur-3xl" />

          <div className="relative z-10 flex flex-col sm:flex-row sm:items-center justify-between gap-5">
            <div className="flex items-start gap-4">
              <div className="w-13 h-13 rounded-2xl bg-gradient-to-br from-indigo-600 via-indigo-700 to-surface-2 text-white flex items-center justify-center font-bold shadow-sm shadow-indigo-600/20 shrink-0 ring-4 ring-indigo-50/60">
                <Building2 className="w-6 h-6" />
              </div>
              <div className="space-y-1">
                <div className="flex flex-wrap items-center gap-2.5">
                  <h1 className="text-xl sm:text-2xl font-bold text-text tracking-tight">
                    {application.jobTitle || "Job Position"}
                  </h1>
                </div>
                <div className="flex flex-wrap items-center gap-2.5 text-xs text-text-muted font-medium pt-0.5">
                  <span className="text-text font-semibold">Han Digital Platform</span>
                  <span>•</span>
                  <span className="flex items-center gap-1.5 text-text-muted">
                    <Calendar className="w-3.5 h-3.5 text-text-faint" />
                    Applied:{" "}
                    <span className="font-semibold text-text">
                      {application.createdAt
                        ? new Date(application.createdAt).toLocaleDateString(undefined, {
                            year: "numeric",
                            month: "short",
                            day: "numeric",
                          })
                        : "Recent"}
                    </span>
                  </span>
                </div>
              </div>
            </div>

            <div className="self-start sm:self-center">
              <StatusBadge text={application.statusLabel || application.status} />
            </div>
          </div>

          {/* Success Notification Banner */}
          {successMessage && (
            <div className="mt-5 flex items-center gap-3 p-3.5 rounded-xl bg-emerald-50 text-emerald-900 border border-emerald-200 text-xs font-medium">
              <CheckCircle2 className="w-4 h-4 shrink-0 text-emerald-600" />
              <span>{successMessage}</span>
            </div>
          )}

          {/* Closure / Respectful Status Notice Banner */}
          {isClosedOrRejected && (
            <div className="mt-4 flex items-start gap-3 p-4 rounded-xl bg-slate-50 dark:bg-surface-2 text-text border border-border text-xs leading-relaxed">
              <Info className="w-4 h-4 shrink-0 text-text-muted mt-0.5" />
              <div>
                <strong className="font-semibold block text-text">
                  Application Status: {application.statusLabel || "Application Closed"}
                </strong>
                <span>
                  {application.status === "JD_DECLINED"
                    ? "You have declined this job specification. We appreciate your consideration and hope to connect again on future opportunities."
                    : "This application is no longer active in our current hiring cycle. We sincerely appreciate your time and enthusiasm for Han Digital, and we encourage you to explore future roles."}
                </span>
              </div>
            </div>
          )}
        </div>

        {/* ═══════════════════════════════════════════════════════════
            FLAGSHIP PIPELINE JOURNEY STEPPER
            ═══════════════════════════════════════════════════════════ */}
        <div className="rounded-2xl bg-surface border border-border p-5 sm:p-6 shadow-xs space-y-5">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 border-b border-border pb-3.5">
            <div>
              <p className="text-[11px] font-bold uppercase tracking-wider text-text-faint">
                Hiring Journey & Round Progression
              </p>
              <p className="text-xs text-text-muted mt-0.5">
                Inspect milestone requirements, review progress, and manage live round updates.
              </p>
            </div>
            <div className="flex items-center gap-2 self-start sm:self-center">
              <span
                className={`inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-semibold ${
                  isClosedOrRejected
                    ? "bg-rose-50 text-rose-700 border border-rose-200/70"
                    : "bg-indigo-50 text-indigo-700 border border-indigo-200/60"
                }`}
              >
                <span
                  className={`w-2 h-2 rounded-full ${
                    isClosedOrRejected ? "bg-rose-600" : "bg-indigo-600 animate-pulse"
                  }`}
                />
                {isClosedOrRejected
                  ? `Stage ${currentStageIndex} · ${application?.statusLabel || "Closed"}`
                  : `Stage ${currentStageIndex} of ${STAGES.length} Active`}
              </span>
            </div>
          </div>

          {/* Connected 6-Stage Stepper Grid */}
          <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-6 gap-3">
            {STAGES.map((stage) => {
              const isCompleted =
                stage.id < currentStageIndex ||
                (stage.id === 1 && isJdConfirmed && currentStageIndex > 1) ||
                (stage.id === 5 && (offer?.status === "ACCEPTED" || rateCard?.status === "ACCEPTED" || currentStageIndex === 6));
              const isCurrent = stage.id === currentStageIndex;
              const isSelected = stage.id === activeStep;
              const isLocked = stage.id > currentStageIndex;
              const isClickable = !isLocked;
              const StageIcon = stage.icon;
              const badgeInfo = getStageBadgeInfo(stage);
              const stageTitle = stage.id === 5 && isFreelancer ? "Commercial Rate Card" : stage.title;
              const stageShortLabel = stage.id === 5 && isFreelancer ? "Rate Card" : stage.shortLabel;
              const stageTagline = stage.id === 5 && isFreelancer ? "Terms & Commercials" : stage.tagline;

              const badgeColors = {
                emerald: "bg-emerald-50 text-emerald-700 border-emerald-200/70",
                indigo: "bg-indigo-50 text-indigo-700 border-indigo-200/70",
                blue: "bg-blue-50 text-blue-700 border-blue-200/70",
                violet: "bg-purple-50 text-purple-700 border-purple-200/70",
                amber: "bg-amber-50 text-amber-800 border-amber-200/70",
                rose: "bg-rose-50 text-rose-800 border-rose-200/70",
                slate: "bg-surface-2 text-text-muted border-border/70"
              };

              return (
                <button
                  key={stage.id}
                  type="button"
                  disabled={isLocked}
                  onClick={() => {
                    if (isClickable) setSelectedStep(stage.id);
                  }}
                  title={
                    isLocked
                      ? `${stage.title} is locked until previous milestones are reached.`
                      : `View ${stage.title} details`
                  }
                  className={`group relative flex flex-col p-3.5 rounded-xl border text-left transition-all duration-200 ${
                    isLocked
                      ? "bg-surface-2/40 border-border/60 opacity-55 cursor-not-allowed select-none"
                      : isSelected && isCurrent && application?.status === "NOT_SELECTED"
                      ? "bg-rose-50/40 border-rose-500 ring-2 ring-rose-500/20 shadow-xs cursor-pointer"
                      : isSelected
                      ? "bg-indigo-50/50 border-indigo-600 ring-2 ring-indigo-500/20 shadow-xs cursor-pointer"
                      : isCompleted
                      ? "bg-surface border-border hover:border-emerald-300 hover:bg-emerald-50/20 cursor-pointer"
                      : isCurrent && application?.status === "NOT_SELECTED"
                      ? "bg-surface border-rose-300 hover:border-rose-400 shadow-2xs cursor-pointer"
                      : isCurrent
                      ? "bg-surface border-amber-300 hover:border-amber-400 shadow-2xs cursor-pointer"
                      : "bg-surface-2 border-border hover:bg-surface hover:border-border-strong cursor-pointer"
                  }`}
                >
                  {/* Top node & badge row */}
                  <div className="flex items-center justify-between w-full mb-2">
                    <div
                      className={`w-7 h-7 rounded-lg flex items-center justify-center font-bold text-xs transition-all ${
                        isCompleted
                          ? "bg-emerald-600 text-white shadow-2xs"
                          : isSelected && isCurrent && application?.status === "NOT_SELECTED"
                          ? "bg-rose-600 text-white shadow-xs"
                          : isSelected
                          ? "bg-indigo-600 text-white shadow-xs"
                          : isCurrent && application?.status === "NOT_SELECTED"
                          ? "bg-rose-600 text-white shadow-2xs"
                          : isCurrent
                          ? "bg-amber-500 text-white shadow-2xs"
                          : isLocked
                          ? "bg-surface-2 text-text-faint border border-border/60"
                          : "bg-surface-2 text-text-muted group-hover:bg-surface-2"
                      }`}
                    >
                      {isCompleted ? (
                        <Check className="w-3.5 h-3.5 stroke-[2.5]" />
                      ) : isCurrent && application?.status === "NOT_SELECTED" ? (
                        <XCircle className="w-3.5 h-3.5" />
                      ) : isLocked ? (
                        <Lock className="w-3.5 h-3.5 text-text-faint" />
                      ) : (
                        <StageIcon className="w-3.5 h-3.5" />
                      )}
                    </div>

                    <span
                      className={`text-[9px] font-bold uppercase tracking-wider px-2 py-0.5 rounded-md border flex items-center gap-1 ${
                        isLocked
                          ? "bg-surface-2 text-text-faint border-border/60"
                          : badgeColors[badgeInfo.type] || badgeColors.slate
                      }`}
                    >
                      {isLocked && <Lock className="w-2.5 h-2.5 text-text-faint" />}
                      {badgeInfo.label}
                    </span>
                  </div>

                  {/* Stage Label & Tagline */}
                  <div className="space-y-0.5">
                    <p
                      className={`text-xs font-bold transition-colors truncate ${
                        isLocked
                          ? "text-text-faint"
                          : isSelected
                          ? "text-indigo-950"
                          : isCompleted
                          ? "text-text"
                          : "text-text"
                      }`}
                    >
                      {stageShortLabel}
                    </p>
                    <p
                      className={`text-[10px] line-clamp-1 font-normal ${
                        isLocked ? "text-text-faint" : "text-text-muted"
                      }`}
                    >
                      {stageTagline}
                    </p>
                  </div>
                </button>
              );
            })}
          </div>
        </div>

        {/* ═══════════════════════════════════════════════════════════
            DYNAMIC CONTEXT-AWARE CONTENT AREA
            ═══════════════════════════════════════════════════════════ */}
        <div className="space-y-6">
          {/* ─────────────────────────────────────────────────────────
              STAGE 1: JD REVIEW & ROLE SPECIFICATIONS
              ───────────────────────────────────────────────────────── */}
          {activeStep === 1 && (
            <div className="space-y-6">
              {/* JD Review Action Banner */}
              {isJdShared ? (
                <div className="border border-amber-200 bg-gradient-to-r from-amber-50/90 via-amber-50/50 to-white rounded-2xl p-5 shadow-2xs flex items-start gap-4">
                  <div className="w-10 h-10 rounded-xl bg-amber-500 text-white flex items-center justify-center shrink-0 shadow-xs">
                    <AlertCircle className="w-5 h-5" />
                  </div>
                  <div className="space-y-0.5 flex-1">
                    <h2 className="text-sm font-bold text-amber-950">
                      Action Required: Review & Confirm Job Specifications
                    </h2>
                    <p className="text-xs text-amber-900 leading-relaxed max-w-3xl">
                      Please examine the workplace location, work shift, and detailed scope of work below. Confirming your agreement will progress your application to the technical review team.
                    </p>
                  </div>
                </div>
              ) : isJdConfirmed ? (
                <div className="border border-emerald-200 bg-emerald-50/60 rounded-2xl p-4.5 shadow-2xs flex items-center gap-3.5">
                  <div className="w-9 h-9 rounded-xl bg-emerald-600 text-white flex items-center justify-center shrink-0 shadow-2xs">
                    <CheckCircle2 className="w-5 h-5" />
                  </div>
                  <div>
                    <h2 className="text-xs font-bold text-emerald-950">Opportunity Confirmed & Accepted</h2>
                    <p className="text-[11px] text-emerald-800 mt-0.5">
                      You have verified and accepted the role criteria. Your application has progressed to profile screening.
                    </p>
                  </div>
                </div>
              ) : isJdDeclined ? (
                <div className="border border-rose-200 bg-rose-50/60 rounded-2xl p-4.5 shadow-2xs flex items-center gap-3.5">
                  <div className="w-9 h-9 rounded-xl bg-rose-600 text-white flex items-center justify-center shrink-0 shadow-2xs">
                    <XCircle className="w-5 h-5" />
                  </div>
                  <div>
                    <h2 className="text-xs font-bold text-rose-950">Opportunity Declined</h2>
                    <p className="text-[11px] text-rose-800 mt-0.5">
                      You declined this position. If you wish to reconsider, please reach out to your recruiter.
                    </p>
                  </div>
                </div>
              ) : null}

              {/* Structured Role Specifications Grid */}
              <div className="rounded-2xl bg-surface border border-border p-5 sm:p-6 shadow-xs space-y-5">
                <div className="flex items-center justify-between border-b border-border pb-3.5">
                  <div className="flex items-center gap-2.5">
                    <div className="w-8 h-8 rounded-lg bg-indigo-50 text-indigo-600 flex items-center justify-center font-bold">
                      <ShieldCheck className="w-4 h-4" />
                    </div>
                    <div>
                      <h2 className="text-sm font-bold text-text">
                        Role Specifications
                      </h2>
                      <p className="text-xs text-text-muted">
                        Mandatory prerequisites and operational terms defined for this position.
                      </p>
                    </div>
                  </div>

                  {isJdShared && (
                    <button
                      type="button"
                      onClick={toggleSelectAll}
                      className="text-xs font-bold text-indigo-600 hover:text-indigo-800 hover:underline cursor-pointer"
                    >
                      {allChecked ? "Deselect All" : "Select All Criteria"}
                    </button>
                  )}
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5">
                  {specs.map((item) => {
                    const Icon = item.icon;
                    const isChecked = checkedItems[item.key];

                    return (
                      <div
                        key={item.key}
                        onClick={isJdShared ? () => toggleCheckItem(item.key) : undefined}
                        className={`relative rounded-xl border p-4 transition-all duration-150 ${
                          isJdShared ? "cursor-pointer hover:border-indigo-300 hover:shadow-2xs" : ""
                        } ${
                          isChecked ? "bg-surface-2 border-border" : "bg-surface border-border opacity-80"
                        }`}
                      >
                        <div className="flex items-start justify-between gap-3">
                          <div className="flex items-center gap-3">
                            <div className="w-9 h-9 rounded-lg bg-surface text-indigo-600 border border-border flex items-center justify-center shrink-0 shadow-2xs">
                              <Icon className="w-4 h-4" />
                            </div>
                            <div>
                              <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                                {item.label}
                              </p>
                              <p className="text-xs font-bold text-text mt-0.5">
                                {item.value}
                              </p>
                            </div>
                          </div>

                          {isJdShared && (
                            <input
                              type="checkbox"
                              checked={isChecked}
                              onChange={() => toggleCheckItem(item.key)}
                              className="w-4 h-4 rounded text-indigo-600 focus:ring-indigo-500 mt-1 cursor-pointer"
                            />
                          )}
                        </div>

                        <p className="text-[10px] text-text-faint mt-2.5 pt-2 border-t border-border/60">
                          {item.help}
                        </p>
                      </div>
                    );
                  })}
                </div>

                {/* Required Skills & Competencies */}
                <div
                  onClick={isJdShared ? () => toggleCheckItem("skills") : undefined}
                  className={`rounded-xl border p-4.5 space-y-2.5 transition-all ${
                    isJdShared ? "cursor-pointer hover:border-indigo-300 hover:shadow-2xs" : ""
                  } ${
                    checkedItems.skills ? "bg-surface-2 border-border" : "bg-surface border-border opacity-80"
                  }`}
                >
                  <div className="flex items-start justify-between gap-3">
                    <div className="flex items-center gap-3">
                      <div className="w-9 h-9 rounded-lg bg-surface text-indigo-600 border border-border flex items-center justify-center shrink-0 shadow-2xs">
                        <Sparkles className="w-4 h-4" />
                      </div>
                      <div>
                        <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                          Required Skills & Technical Competencies
                        </p>
                        <p className="text-xs text-text-muted mt-0.5">
                          Key technologies and domain capabilities
                        </p>
                      </div>
                    </div>

                    {isJdShared && (
                      <input
                        type="checkbox"
                        checked={checkedItems.skills}
                        onChange={() => toggleCheckItem("skills")}
                        className="w-4 h-4 rounded text-indigo-600 focus:ring-indigo-500 cursor-pointer"
                      />
                    )}
                  </div>

                  <div className="pt-1.5">
                    {skillList.length > 0 ? (
                      <div className="flex flex-wrap gap-2">
                        {skillList.map((skill, idx) => (
                          <span
                            key={idx}
                            className="inline-flex items-center px-2.5 py-1 rounded-lg text-xs font-semibold bg-surface text-text border border-border shadow-2xs"
                          >
                            {skill}
                          </span>
                        ))}
                      </div>
                    ) : (
                      <p className="text-xs font-semibold text-text">
                        {application.skills || "As detailed in the job description"}
                      </p>
                    )}
                  </div>
                </div>

                {/* Full Scope of Work / JD Description */}
                <div
                  onClick={isJdShared ? () => toggleCheckItem("description") : undefined}
                  className={`rounded-xl border p-4.5 space-y-2.5 transition-all ${
                    isJdShared ? "cursor-pointer hover:border-indigo-300 hover:shadow-2xs" : ""
                  } ${
                    checkedItems.description ? "bg-surface-2 border-border" : "bg-surface border-border opacity-80"
                  }`}
                >
                  <div className="flex items-center justify-between pb-2 border-b border-border/60">
                    <div className="flex items-center gap-2">
                      <div className="w-7 h-7 rounded-md bg-surface border border-border text-text flex items-center justify-center">
                        <FileText className="w-3.5 h-3.5" />
                      </div>
                      <h3 className="text-xs font-bold text-text">
                        Job Description & Scope of Responsibilities
                      </h3>
                    </div>

                    {isJdShared && (
                      <input
                        type="checkbox"
                        checked={checkedItems.description}
                        onChange={() => toggleCheckItem("description")}
                        className="w-4 h-4 rounded text-indigo-600 focus:ring-indigo-500 cursor-pointer"
                      />
                    )}
                  </div>

                  <div className="bg-surface border border-border rounded-xl p-4 text-xs text-text leading-relaxed max-h-72 overflow-y-auto whitespace-pre-wrap font-sans shadow-2xs">
                    {application.description || "Responsible for managing enterprise core networks."}
                  </div>
                  {/* Freelance roles: scope, deliverables and timeline (no commercial terms are sent). */}
                  {application.engagement && (
                    <div className="bg-surface border border-border rounded-xl p-4 text-xs text-text mt-3">
                      <h4 className="text-xs font-bold text-text mb-2">Freelance engagement</h4>
                      <EngagementDetails engagement={application.engagement} />
                    </div>
                  )}
                </div>
              </div>

              {/* Interactive Decision Footer (When Awaiting Confirmation) */}
              {isJdShared && !successMessage && (
                <div className="rounded-2xl bg-surface border border-border p-5 sm:p-6 shadow-xs space-y-4">
                  {decliningMode ? (
                    <div className="space-y-3.5">
                      <div>
                        <h3 className="text-xs font-bold text-rose-950 flex items-center gap-2">
                          <XCircle className="w-4 h-4 text-rose-600" />
                          Decline Role
                        </h3>
                        <p className="text-xs text-text-muted mt-0.5">
                          Please let us know your reasons so we can refine future opportunities.
                        </p>
                      </div>

                      <div className="space-y-1.5">
                        <label className="text-xs font-semibold text-text">
                          Reason / Comments <span className="text-rose-500">*</span>
                        </label>
                        <textarea
                          rows={3}
                          value={comments}
                          onChange={(e) => setComments(e.target.value)}
                          placeholder="Let us know why you are declining (e.g. Location is too far, compensation mismatch)..."
                          className="w-full text-xs rounded-xl border border-border p-3 text-text focus:outline-none focus:ring-2 focus:ring-rose-500"
                        />
                      </div>

                      {submitError && (
                        <p className="text-xs text-rose-600 font-medium">{submitError}</p>
                      )}

                      <div className="flex gap-3 pt-1">
                        <button
                          type="button"
                          className="flex-1 py-2.5 rounded-xl border border-border text-xs font-semibold text-text hover:bg-surface-2 cursor-pointer"
                          onClick={() => setDecliningMode(false)}
                          disabled={submitting}
                        >
                          Back to Review
                        </button>
                        <button
                          type="button"
                          className="flex-1 py-2.5 rounded-xl bg-rose-600 hover:bg-rose-700 text-white text-xs font-semibold shadow-xs cursor-pointer disabled:opacity-50"
                          disabled={submitting}
                          onClick={() => handleRespond(false)}
                        >
                          {submitting ? "Submitting..." : "Confirm Decline"}
                        </button>
                      </div>
                    </div>
                  ) : (
                    <div className="space-y-4">
                      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 text-xs text-text-muted">
                        <span className="font-semibold text-text">
                          Checklist agreement progress:
                        </span>
                        <div className="flex items-center gap-2">
                          <div className="w-28 h-2 bg-surface-2 rounded-full overflow-hidden border border-border">
                            <div
                              className="h-full bg-emerald-500 transition-all duration-300"
                              style={{ width: `${(selectedCount / CHECKLIST_KEYS.length) * 100}%` }}
                            />
                          </div>
                          <span className="font-bold text-text">
                            {selectedCount} of {CHECKLIST_KEYS.length} confirmed
                          </span>
                        </div>
                      </div>

                      {submitError && (
                        <p className="text-xs text-rose-600 font-medium">{submitError}</p>
                      )}

                      <div className="flex flex-col sm:flex-row gap-3 pt-1">
                        <button
                          type="button"
                          className="w-full sm:w-1/3 py-2.5 rounded-xl border border-border text-xs font-semibold text-text hover:bg-surface-2 cursor-pointer"
                          onClick={() => setDecliningMode(true)}
                          disabled={submitting}
                        >
                          Decline Role
                        </button>
                        <button
                          type="button"
                          className="w-full sm:w-2/3 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-bold shadow-sm shadow-indigo-200 hover:shadow-indigo-300 transition-all cursor-pointer flex items-center justify-center gap-2 disabled:opacity-50"
                          disabled={submitting}
                          onClick={() => handleRespond(true)}
                        >
                          <Check className="w-4 h-4 stroke-[2.5]" />
                          <span>{submitting ? "Submitting Confirmation..." : "Confirm & Accept Role"}</span>
                        </button>
                      </div>
                    </div>
                  )}
                </div>
              )}
            </div>
          )}

          {/* ─────────────────────────────────────────────────────────
              STAGE 2: PROFILE SCREENING & ELIGIBILITY
              ───────────────────────────────────────────────────────── */}
          {activeStep === 2 && (
            <div className="rounded-2xl bg-surface border border-border p-5 sm:p-6 shadow-xs space-y-5">
              <div className="flex items-center justify-between pb-3.5 border-b border-border">
                <div className="flex items-center gap-3">
                  <div
                    className={`w-10 h-10 rounded-xl ${
                      application?.status === "NOT_SELECTED" ? "bg-rose-600" : "bg-purple-600"
                    } text-white flex items-center justify-center font-bold shadow-xs`}
                  >
                    {application?.status === "NOT_SELECTED" ? <XCircle className="w-5 h-5" /> : <User className="w-5 h-5" />}
                  </div>
                  <div>
                    <h2 className="text-sm font-bold text-text">
                      Screening & Profile Verification
                    </h2>
                    <p className="text-xs text-text-muted mt-0.5">
                      Stage 2 · Eligibility audit, resume parsing, and hiring manager review.
                    </p>
                  </div>
                </div>

                <span
                  className={`text-xs font-bold px-3 py-1 rounded-full ${
                    application?.status === "NOT_SELECTED"
                      ? "text-rose-700 bg-rose-50 border border-rose-200"
                      : "text-purple-700 bg-purple-50 border border-purple-200"
                  }`}
                >
                  {application?.status === "NOT_SELECTED" ? "Not Selected" : "In Progress"}
                </span>
              </div>

              {application?.status === "NOT_SELECTED" ? (
                <div className="p-4 rounded-xl bg-gradient-to-r from-danger/10 to-surface-2/40 border border-rose-200 text-xs text-rose-950 flex items-start gap-3">
                  <XCircle className="w-4 h-4 text-rose-600 shrink-0 mt-0.5" />
                  <div className="space-y-0.5">
                    <p className="font-bold text-rose-900">Application Update: Screening Concluded</p>
                    <p className="text-text-muted leading-relaxed text-xs">
                      Thank you for reviewing the role specifications. Following profile screening and technical alignment against our current requisition requirements, the hiring team has decided not to proceed further with this application. We invite you to view other opportunities on our career portal.
                    </p>
                  </div>
                </div>
              ) : (
                <div className="p-4 rounded-xl bg-gradient-to-r from-purple-50/70 to-indigo-50/40 border border-purple-100 text-xs text-purple-950 flex items-start gap-3">
                  <Info className="w-4 h-4 text-purple-600 shrink-0 mt-0.5" />
                  <div className="space-y-0.5">
                    <p className="font-bold text-text">What happens during profile screening?</p>
                    <p className="text-text-muted leading-relaxed text-xs">
                      Our talent acquisition team and technical panel analyze your background, domain experience, and role preferences against requisition criteria. Shortlisted candidates are invited directly to Technical Interview Rounds.
                    </p>
                  </div>
                </div>
              )}

              <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5">
                <div className="bg-surface-2 border border-border rounded-xl p-4 space-y-0.5">
                  <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                    Candidate Profile
                  </p>
                  <p className="text-xs font-bold text-text">{candidateName}</p>
                  <p className="text-[11px] text-text-muted font-mono truncate">{user?.email || user?.username}</p>
                </div>

                <div className="bg-surface-2 border border-border rounded-xl p-4 space-y-0.5">
                  <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                    Role Evaluated
                  </p>
                  <p className="text-xs font-bold text-text truncate">
                    {application.jobTitle}
                  </p>
                  <p className="text-[11px] text-text-muted font-mono">{refCode}</p>
                </div>

                <div className="bg-surface-2 border border-border rounded-xl p-4 space-y-0.5">
                  <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                    Screening Status
                  </p>
                  <p
                    className={`text-xs font-bold ${
                      application?.status === "NOT_SELECTED" ? "text-rose-600" : "text-indigo-600"
                    }`}
                  >
                    {application.statusLabel || (application?.status === "NOT_SELECTED" ? "Not Selected" : "Under Review")}
                  </p>
                  <p className="text-[11px] text-text-muted">
                    {application?.status === "NOT_SELECTED"
                      ? "Not shortlisted for interviews"
                      : isJdConfirmed
                      ? "Role verified; progressing"
                      : "Pending agreement"}
                  </p>
                </div>
              </div>
            </div>
          )}

          {/* ─────────────────────────────────────────────────────────
              STAGE 3: TECHNICAL EVALUATION (L1/L2)
              ───────────────────────────────────────────────────────── */}
          {activeStep === 3 && (
            <div className="space-y-6">
              {/* Scheduled Technical Interviews List */}
              {technicalInterviews && technicalInterviews.length > 0 ? (
                <div className="space-y-4">
                  {technicalInterviews.map((iv, idx) => (
                    <InterviewCard
                      key={iv.id || idx}
                      iv={iv}
                      refCode={refCode}
                      copiedInterviewId={copiedInterviewId}
                      handleCopyLink={handleCopyLink}
                    />
                  ))}
                </div>
              ) : (
                <div className="rounded-2xl bg-surface border border-border p-5 sm:p-6 shadow-xs space-y-5">
                  <div className="flex items-center justify-between pb-3.5 border-b border-border">
                    <div className="flex items-center gap-3">
                      <div className="w-10 h-10 rounded-xl bg-blue-600 text-white flex items-center justify-center font-bold shadow-xs">
                        <Video className="w-5 h-5" />
                      </div>
                      <div>
                        <h2 className="text-sm font-bold text-text">
                          Interview Rounds & Technical Evaluation
                        </h2>
                        <p className="text-xs text-text-muted mt-0.5">
                          Stage 3 · Technical coding assessments, architecture deep-dives, and problem solving.
                        </p>
                      </div>
                    </div>

                    <span className="text-xs font-bold text-blue-700 bg-blue-50 border border-blue-200 px-3 py-1 rounded-full">
                      Technical Stage
                    </span>
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5">
                    <div className="bg-surface-2 border border-border rounded-xl p-4">
                      <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                        Current Stage
                      </p>
                      <p className="text-xs font-bold text-text mt-1">
                        {application.status === "INTERVIEW_SCHEDULED" || application.status === "INTERVIEW"
                          ? "Technical Assessment"
                          : application.status === "INTERVIEWED" || application.status === "FINAL_REVIEW"
                          ? "Final Evaluation"
                          : "Round Preparation"}
                      </p>
                      <p className="text-[11px] text-text-muted mt-0.5">Virtual 1:1 Panel</p>
                    </div>

                    <div className="bg-surface-2 border border-border rounded-xl p-4">
                      <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                        Delivery Mode
                      </p>
                      <p className="text-xs font-bold text-text mt-1">
                        Video Conference
                      </p>
                      <p className="text-[11px] text-text-muted mt-0.5">Google Meet / MS Teams</p>
                    </div>

                    <div className="bg-surface-2 border border-border rounded-xl p-4">
                      <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                        Application State
                      </p>
                      <p className="text-xs font-bold text-indigo-600 mt-1">
                        {application.statusLabel || "In Evaluation"}
                      </p>
                      <p className="text-[11px] text-text-muted mt-0.5 font-mono">{refCode}</p>
                    </div>
                  </div>
                </div>
              )}

              {/* Technical Preparation Guidelines */}
              <div className="p-4 rounded-xl bg-gradient-to-r from-blue-50/70 to-indigo-50/40 border border-blue-100 text-xs text-blue-950 flex items-start gap-3">
                <Calendar className="w-4 h-4 text-blue-600 shrink-0 mt-0.5" />
                <div className="space-y-0.5">
                  <p className="font-bold text-text">Technical Preparation Guidelines</p>
                  <p className="text-text-muted leading-relaxed text-xs">
                    Please prepare a quiet setting, have your IDE ready for code pairing, and test your microphone and camera. Direct meeting invites will be sent to your registered email.
                  </p>
                </div>
              </div>
            </div>
          )}

          {/* ─────────────────────────────────────────────────────────
              STAGE 4: LEADERSHIP & HR FITMENT ROUND (FINAL REVIEW)
              ───────────────────────────────────────────────────────── */}
          {activeStep === 4 && (
            <div className="space-y-6">
              {/* Scheduled HR & Managerial Interviews in Stage 4 */}
              {finalReviewInterviews && finalReviewInterviews.length > 0 && (
                <div className="space-y-4">
                  {finalReviewInterviews.map((iv, idx) => (
                    <InterviewCard
                      key={iv.id || idx}
                      iv={iv}
                      refCode={refCode}
                      copiedInterviewId={copiedInterviewId}
                      handleCopyLink={handleCopyLink}
                    />
                  ))}
                </div>
              )}

              {/* Leadership & Managerial Stage Overview */}
              <div className="rounded-2xl bg-surface border border-border p-5 sm:p-6 shadow-xs space-y-5">
                <div className="flex items-center justify-between pb-3.5 border-b border-border">
                  <div className="flex items-center gap-3">
                    <div className="w-10 h-10 rounded-xl bg-violet-600 text-white flex items-center justify-center font-bold shadow-xs">
                      <Users className="w-5 h-5" />
                    </div>
                    <div>
                      <h2 className="text-sm font-bold text-text">
                        Leadership & Managerial Review
                      </h2>
                      <p className="text-xs text-text-muted mt-0.5">
                        Stage 4 · Fitment, team alignment, growth roadmap, and final compensation alignment.
                      </p>
                    </div>
                  </div>

                  <span className="text-xs font-bold text-violet-700 bg-violet-50 border border-violet-200 px-3 py-1 rounded-full">
                    Managerial Stage
                  </span>
                </div>

                <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5">
                  <div className="bg-surface-2 border border-border rounded-xl p-4">
                    <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                      Review Panel
                    </p>
                    <p className="text-xs font-bold text-text mt-1">
                      Hiring Manager & Leadership
                    </p>
                    <p className="text-[11px] text-text-muted mt-0.5">Strategic & Team Fitment</p>
                  </div>

                  <div className="bg-surface-2 border border-border rounded-xl p-4">
                    <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                      Discussion Focus
                    </p>
                    <p className="text-xs font-bold text-text mt-1">
                      Role Scope & Culture
                    </p>
                    <p className="text-[11px] text-text-muted mt-0.5">Team Placement</p>
                  </div>

                  <div className="bg-surface-2 border border-border rounded-xl p-4">
                    <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                      Next Milestone
                    </p>
                    <p className="text-xs font-bold text-indigo-600 mt-1">
                      {isFreelancer ? "Freelance Rate Card" : "Job Offer Letter"}
                    </p>
                    <p className="text-[11px] text-text-muted mt-0.5">
                      {isFreelancer ? "Commercial Agreement Review" : "Official Package Extension"}
                    </p>
                  </div>
                </div>

                <div className="p-4 rounded-xl bg-gradient-to-r from-violet-50/70 to-indigo-50/40 border border-violet-100 text-xs text-violet-950 flex items-start gap-3">
                  <Sparkle className="w-4 h-4 text-violet-600 shrink-0 mt-0.5" />
                  <div className="space-y-0.5">
                    <p className="font-bold text-text">What to expect during leadership discussion?</p>
                    <p className="text-text-muted leading-relaxed text-xs">
                      This round focuses on your career ambitions, team fitment, and clarifying expectations on project ownership. Following this stage, successful candidates receive the official employment offer.
                    </p>
                  </div>
                </div>
              </div>
            </div>
          )}

          {/* ─────────────────────────────────────────────────────────
              STAGE 5: OFFICIAL JOB OFFER LETTER(S)
              ───────────────────────────────────────────────────────── */}
          {activeStep === 5 && (
            <div className="space-y-6">
              {isFreelancer ? (
                rateCard ? (
                  <div className="rounded-2xl border border-border bg-surface p-6 sm:p-7 shadow-xs space-y-6">
                    {/* Rate card header */}
                    <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 pb-4 border-b border-border">
                      <div className="flex items-center gap-3.5">
                        <div className={`w-11 h-11 rounded-xl text-white flex items-center justify-center font-bold shadow-xs shrink-0 ring-3 ${
                          rateCard.status === "ACCEPTED"
                            ? "bg-gradient-to-br from-emerald-600 to-teal-700 ring-emerald-50"
                            : rateCard.status === "REVISION_REQUESTED"
                            ? "bg-gradient-to-br from-amber-600 to-amber-800 ring-amber-50"
                            : rateCard.status === "SENT"
                            ? "bg-gradient-to-br from-indigo-600 to-indigo-800 ring-indigo-50"
                            : "bg-gradient-to-br from-slate-600 to-slate-800 ring-slate-100"
                        }`}>
                          <Award className="w-5 h-5" />
                        </div>
                        <div>
                          <div className="flex flex-wrap items-center gap-2">
                            <h2 className="text-base font-bold text-text">
                              Consulting Rate Card & Commercial Terms
                            </h2>
                            <span className="px-2 py-0.5 rounded-full text-[10px] font-bold uppercase tracking-wider bg-surface-2 text-text-muted border border-border">
                              v{rateCard.version || 1}
                            </span>
                            <span className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold uppercase tracking-wider ${
                              rateCard.status === "ACCEPTED"
                                ? "bg-emerald-100 text-emerald-800 border border-emerald-200"
                                : rateCard.status === "REVISION_REQUESTED"
                                ? "bg-amber-100 text-amber-800 border border-amber-200"
                                : rateCard.status === "SENT"
                                ? "bg-indigo-100 text-indigo-800 border border-indigo-200"
                                : "bg-amber-50 text-amber-800 border border-amber-200"
                            }`}>
                              {rateCard.status === "DRAFT" ? "Drafting Terms" : (rateCard.status || "DRAFT")}
                            </span>
                          </div>
                          <p className="text-xs text-text-muted mt-0.5">
                            {rateCard.sentAt
                              ? `Issued on ${new Date(rateCard.sentAt).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" })}`
                              : "Prepared for freelance / consulting engagement"}
                          </p>
                        </div>
                      </div>

                      <div className="sm:text-right">
                        <span className="text-[11px] uppercase tracking-wider text-text-faint font-semibold block">Agreed Rate</span>
                        <span className="text-xl font-black text-text font-mono">
                          {rateCard.currency || "INR"} {Number(rateCard.rate).toLocaleString("en-IN")}
                          <span className="text-xs font-normal text-text-muted ml-1">/ {rateCard.billingType?.toLowerCase() || "hour"}</span>
                        </span>
                      </div>
                    </div>

                    {/* Rate card details grid */}
                    <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 gap-3.5">
                      <div className="p-4 rounded-xl bg-surface-2/60 border border-border/80">
                        <span className="text-[11px] uppercase tracking-wider text-text-faint font-semibold block">Designated Role</span>
                        <span className="text-sm font-bold text-text mt-0.5 block">{rateCard.role || application?.jobTitle || "Consultant"}</span>
                      </div>
                      <div className="p-4 rounded-xl bg-surface-2/60 border border-border/80">
                        <span className="text-[11px] uppercase tracking-wider text-text-faint font-semibold block">Billing Structure</span>
                        <span className="text-sm font-bold text-text mt-0.5 block">{rateCard.billingType || "HOURLY"}</span>
                      </div>
                      <div className="p-4 rounded-xl bg-surface-2/60 border border-border/80">
                        <span className="text-[11px] uppercase tracking-wider text-text-faint font-semibold block">Maximum Hours</span>
                        <span className="text-sm font-bold text-text mt-0.5 block">
                          {rateCard.maxHours ? `${rateCard.maxHours} hrs / week` : "Uncapped / Project-based"}
                        </span>
                      </div>
                      <div className="p-4 rounded-xl bg-surface-2/60 border border-border/80">
                        <span className="text-[11px] uppercase tracking-wider text-text-faint font-semibold block">Engagement Period</span>
                        <span className="text-sm font-bold text-text mt-0.5 block">
                          {rateCard.startDate || "Immediate"} → {rateCard.endDate || "Open ended"}
                        </span>
                      </div>
                      <div className="p-4 rounded-xl bg-surface-2/60 border border-border/80">
                        <span className="text-[11px] uppercase tracking-wider text-text-faint font-semibold block">Project Scope</span>
                        <span className="text-sm font-bold text-text mt-0.5 block">{rateCard.project || application?.jobTitle || "Client Project"}</span>
                      </div>
                      <div className="p-4 rounded-xl bg-surface-2/60 border border-border/80">
                        <span className="text-[11px] uppercase tracking-wider text-text-faint font-semibold block">Contract Type</span>
                        <span className="text-sm font-bold text-text mt-0.5 block">{rateCard.employmentType || "FREELANCER"}</span>
                      </div>
                    </div>

                    {/* Commercial notes */}
                    {rateCard.notes && (
                      <div className="p-4 rounded-xl bg-surface-2/40 border border-border text-xs text-text-muted">
                        <span className="font-bold text-text block mb-1">Commercial Notes:</span>
                        <p className="whitespace-pre-wrap">{rateCard.notes}</p>
                      </div>
                    )}

                    {/* Status banners & actions */}
                    {rateCard.status === "DRAFT" && (
                      <div className="p-4 rounded-xl bg-amber-50/70 border border-amber-200 text-xs text-amber-900 flex items-start gap-3">
                        <Clock className="w-4 h-4 text-amber-600 shrink-0 mt-0.5" />
                        <div>
                          <p className="font-bold text-amber-950">Drafting in Progress</p>
                          <p className="text-amber-800 text-[11px] mt-0.5">
                            The hiring team has generated this commercial rate card for your engagement. Once the recruiter finalizes and formally sends the terms, you will be able to review and confirm acceptance right here.
                          </p>
                        </div>
                      </div>
                    )}

                    {rateCard.status === "SENT" && (
                      <div className="space-y-4 pt-2 border-t border-border">
                        <div className="p-4 rounded-xl bg-indigo-50/70 border border-indigo-200 text-xs text-indigo-900 flex items-start gap-3">
                          <Sparkle className="w-4 h-4 text-indigo-600 shrink-0 mt-0.5" />
                          <div>
                            <p className="font-bold text-indigo-950">Action Required: Review & Accept Terms</p>
                            <p className="text-indigo-800 text-[11px] mt-0.5">
                              Please inspect the agreed rate and commercial terms above. You can accept the rate card to confirm your engagement or request an adjustment if changes are needed.
                            </p>
                          </div>
                        </div>

                        {revisingRateCardMode ? (
                          <div className="p-4 rounded-xl border border-amber-200 bg-amber-50/40 space-y-3">
                            <label className="text-xs font-bold text-amber-950 block">
                              What adjustments would you like to request?
                            </label>
                            <textarea
                              rows={3}
                              value={rateCardComments}
                              onChange={(e) => setRateCardComments(e.target.value)}
                              placeholder="e.g. Please consider 300 INR/hr or adjust the maximum weekly hours..."
                              className="w-full p-2.5 rounded-lg border border-border text-xs bg-surface text-text focus:outline-none focus:ring-1.5 focus:ring-primary"
                            />
                            {rateCardSubmitError && (
                              <p className="text-xs text-rose-600 font-semibold">{rateCardSubmitError}</p>
                            )}
                            <div className="flex items-center gap-2 justify-end">
                              <button
                                type="button"
                                disabled={rateCardSubmitting}
                                onClick={() => setRevisingRateCardMode(false)}
                                className="px-3.5 py-1.5 rounded-lg border border-border text-xs text-text-muted hover:text-text"
                              >
                                Cancel
                              </button>
                              <button
                                type="button"
                                disabled={rateCardSubmitting}
                                onClick={() => handleRateCardDecision("REQUEST_REVISION")}
                                className="px-4 py-1.5 rounded-lg bg-amber-600 hover:bg-amber-700 text-white text-xs font-bold"
                              >
                                {rateCardSubmitting ? "Submitting..." : "Send Revision Request"}
                              </button>
                            </div>
                          </div>
                        ) : (
                          <div className="flex flex-col sm:flex-row items-center justify-end gap-3">
                            <button
                              type="button"
                              disabled={rateCardSubmitting}
                              onClick={() => setRevisingRateCardMode(true)}
                              className="w-full sm:w-auto px-5 py-2.5 rounded-xl border border-amber-300 text-amber-800 hover:bg-amber-50 text-xs font-bold transition-all"
                            >
                              Request Revision
                            </button>
                            <button
                              type="button"
                              disabled={rateCardSubmitting}
                              onClick={() => handleRateCardDecision("ACCEPT")}
                              className="w-full sm:w-auto px-6 py-2.5 rounded-xl bg-gradient-to-r from-emerald-600 to-teal-600 hover:from-emerald-700 hover:to-teal-700 text-white text-xs font-bold transition-all shadow-sm flex items-center justify-center gap-2"
                            >
                              <CheckCircle2 className="w-4 h-4" />
                              Accept Commercial Terms & Rate Card
                            </button>
                          </div>
                        )}
                      </div>
                    )}

                    {rateCard.status === "ACCEPTED" && (
                      <div className="p-4.5 rounded-xl bg-emerald-50 dark:bg-emerald-950/40 text-emerald-900 dark:text-emerald-200 border border-emerald-200 dark:border-emerald-800 text-xs font-medium flex flex-col sm:flex-row sm:items-center justify-between gap-3.5">
                        <div className="flex items-center gap-3.5">
                          <CheckCircle2 className="w-5 h-5 text-emerald-600 dark:text-emerald-400 shrink-0" />
                          <div>
                            <p className="font-bold text-emerald-950 dark:text-emerald-100 text-xs">Rate Card Formally Accepted</p>
                            <p className="text-emerald-800 dark:text-emerald-300 text-[11px] mt-0.5">
                              You accepted these commercial terms. Our onboarding team will contact you with the consulting agreement and setup paperwork.
                            </p>
                          </div>
                        </div>
                        <button
                          type="button"
                          onClick={() => window.print()}
                          className="px-3.5 py-1.5 rounded-xl bg-emerald-600 hover:bg-emerald-700 text-white font-semibold text-xs flex items-center justify-center gap-1.5 shadow-2xs transition-colors shrink-0 cursor-pointer"
                        >
                          <Download className="w-3.5 h-3.5" />
                          <span>Print Terms</span>
                        </button>
                      </div>
                    )}

                    {rateCard.status === "REVISION_REQUESTED" && (
                      <div className="p-4 rounded-xl bg-amber-50 text-amber-900 border border-amber-200 text-xs font-medium flex items-start gap-3">
                        <Clock className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
                        <div>
                          <p className="font-bold text-amber-950 text-xs">Revision Under Review</p>
                          <p className="text-amber-800 text-[11px] mt-0.5">
                            You requested adjustments on this rate card{rateCard.revisionNotes ? `: "${rateCard.revisionNotes}"` : ""}. The hiring team has been notified and will issue an updated revision.
                          </p>
                        </div>
                      </div>
                    )}
                  </div>
                ) : (
                  <div className="rounded-2xl border border-border bg-surface p-8 text-center space-y-3.5 shadow-xs">
                    <div className="w-12 h-12 rounded-xl bg-surface-2 text-text-faint flex items-center justify-center mx-auto ring-4 ring-surface">
                      <FileText className="w-6 h-6" />
                    </div>
                    <div className="space-y-1 max-w-md mx-auto">
                      <h3 className="text-sm font-bold text-text">
                        Commercial Terms & Rate Card Pending
                      </h3>
                      <p className="text-xs text-text-muted leading-relaxed">
                        As this is a contract / freelancer role, your official commercial terms and rate card will be prepared here once evaluations are completed by the hiring team.
                      </p>
                    </div>
                  </div>
                )
              ) : sortedOffers && sortedOffers.length > 0 ? (
                <div className="space-y-5">
                  {sortedOffers.length > 1 && (
                    <div className="flex items-center justify-between pb-1 px-1">
                      <div>
                        <h3 className="text-sm font-bold text-text">Offer History & Extended Letters</h3>
                        <p className="text-xs text-text-muted">
                          {sortedOffers.length} total offers extended (ordered newest to oldest)
                        </p>
                      </div>
                    </div>
                  )}
                  {sortedOffers.map((currentOffer, idx) => {
                    const isExpired = isOfferPastExpiry(currentOffer);
                    const isLatest = idx === 0;

                    return (
                      <div
                        key={currentOffer.id || idx}
                        className={`rounded-2xl border bg-surface p-6 sm:p-7 shadow-xs space-y-6 transition-all ${
                          isLatest
                            ? "border-border ring-1 ring-indigo-500/10"
                            : "border-border/70 bg-surface-2/30 opacity-90"
                        }`}
                      >
                        {/* Header bar */}
                        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 pb-4 border-b border-border">
                          <div className="flex items-center gap-3.5">
                            <div className={`w-11 h-11 rounded-xl text-white flex items-center justify-center font-bold shadow-xs shrink-0 ring-3 ${
                              currentOffer.status === "ACCEPTED"
                                ? "bg-gradient-to-br from-emerald-600 to-teal-700 ring-emerald-50"
                                : currentOffer.status === "DECLINED"
                                ? "bg-gradient-to-br from-rose-600 to-rose-800 ring-rose-50"
                                : currentOffer.status === "WITHDRAWN"
                                ? "bg-gradient-to-br from-slate-500 to-slate-700 ring-surface"
                                : "bg-gradient-to-br from-indigo-600 to-indigo-800 ring-indigo-50"
                            }`}>
                              <Award className="w-5 h-5" />
                            </div>
                            <div>
                              <div className="flex flex-wrap items-center gap-2">
                                <h2 className="text-base font-bold text-text">
                                  Official Job Offer Letter
                                </h2>
                                {sortedOffers.length > 1 && (
                                  <span
                                    className={`px-2.5 py-0.5 rounded-full text-[10px] font-bold uppercase tracking-wider ${
                                      isLatest
                                        ? "bg-indigo-50 text-indigo-700 border border-indigo-200"
                                        : "bg-surface-2 text-text-muted border border-border"
                                    }`}
                                  >
                                    {isLatest ? "Latest Offer" : `Offer #${sortedOffers.length - idx} (Superseded)`}
                                  </span>
                                )}
                                <span
                                  className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold uppercase tracking-wider ${
                                    currentOffer.status === "ACCEPTED"
                                      ? "bg-emerald-100 text-emerald-800 border border-emerald-200"
                                      : currentOffer.status === "DECLINED"
                                      ? "bg-rose-100 text-rose-800 border border-rose-200"
                                      : currentOffer.status === "WITHDRAWN"
                                      ? "bg-surface-2 text-text border border-border"
                                      : isExpired
                                      ? "bg-surface-2 text-text border border-border"
                                      : "bg-amber-100 text-amber-800 border border-amber-200"
                                  }`}
                                >
                                  {isExpired && currentOffer.status === "PENDING"
                                    ? "EXPIRED"
                                    : currentOffer.status || "Offer Extended"}
                                </span>
                              </div>
                              <p className="text-xs text-text-muted mt-0.5">
                                {currentOffer.createdAt
                                  ? `Extended on ${new Date(currentOffer.createdAt).toLocaleDateString(undefined, {
                                      day: "numeric",
                                      month: "short",
                                      year: "numeric",
                                    })}`
                                  : "An official employment offer has been extended for this application."}
                              </p>
                            </div>
                          </div>

                          {currentOffer.expiresAt && (
                            <div
                              className={`text-xs px-3 py-1.5 rounded-xl border shadow-2xs ${
                                isExpired
                                  ? "bg-rose-50 border-rose-200 text-rose-800"
                                  : "bg-surface-2 border-border text-text-muted"
                              }`}
                            >
                              <span className={isExpired ? "text-rose-500 font-bold" : "text-text-faint font-medium"}>
                                {isExpired ? "Expired: " : "Valid Until: "}
                              </span>
                              <span className={`font-bold ${isExpired ? "text-rose-900" : "text-text"}`}>
                                {new Date(currentOffer.expiresAt).toLocaleDateString(undefined, {
                                  day: "numeric",
                                  month: "short",
                                  year: "numeric",
                                  hour: "2-digit",
                                  minute: "2-digit",
                                })}
                              </span>
                            </div>
                          )}
                        </div>

                        {/* Offer Metrics Key Details Grid */}
                        <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5">
                          <div className="bg-surface-2 rounded-xl p-4.5 border border-border">
                            <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                              Offered Compensation (CTC)
                            </p>
                            <p className="text-xl font-black text-indigo-700 mt-1">
                              {formatCurrency(currentOffer.salary, currentOffer.currency)}
                            </p>
                            <p className="text-[10px] text-text-faint mt-0.5 font-mono">{currentOffer.currency || "INR"}</p>
                          </div>

                          <div className="bg-surface-2 rounded-xl p-4.5 border border-border">
                            <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                              Employment Type
                            </p>
                            <p className="text-sm font-bold text-text mt-1">
                              {currentOffer.employmentType ? currentOffer.employmentType.replace("_", " ") : "FULL TIME"}
                            </p>
                            <p className="text-[11px] text-text-faint mt-0.5">{isFreelancer ? "Freelance / Consulting Engagement" : "Direct Employment"}</p>
                          </div>

                          <div className="bg-surface-2 rounded-xl p-4.5 border border-border">
                            <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                              Position / Role
                            </p>
                            <p className="text-sm font-bold text-text mt-1 truncate">
                              {currentOffer.jobTitle || application.jobTitle}
                            </p>
                            <p className="text-[11px] text-text-faint mt-0.5 font-mono">{refCode}</p>
                          </div>
                        </div>

                        {/* Decision Actions when PENDING and not expired */}
                        {currentOffer.status === "PENDING" && !isExpired && (
                          <div className="pt-1">
                            {decliningOfferMode ? (
                              <div className="space-y-3 bg-surface p-4.5 rounded-xl border border-rose-200 shadow-2xs">
                                <p className="text-xs font-bold text-rose-950">
                                  Please let us know your reason for declining the offer:
                                </p>
                                <textarea
                                  rows={2}
                                  value={offerComments}
                                  onChange={(e) => setOfferComments(e.target.value)}
                                  placeholder="Accepted another offer, compensation mismatch, location constraint..."
                                  className="w-full text-xs rounded-xl border border-border p-3 text-text focus:outline-none focus:ring-2 focus:ring-rose-500"
                                />
                                {offerSubmitError && (
                                  <p className="text-xs text-rose-600 font-medium">{offerSubmitError}</p>
                                )}
                                <div className="flex gap-2.5">
                                  <button
                                    type="button"
                                    onClick={() => setDecliningOfferMode(false)}
                                    className="flex-1 py-2 rounded-xl border border-border text-xs font-semibold text-text hover:bg-surface-2 cursor-pointer"
                                    disabled={offerSubmitting}
                                  >
                                    Cancel
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => handleOfferDecision("DECLINE")}
                                    className="flex-1 py-2 rounded-xl bg-rose-600 hover:bg-rose-700 text-white text-xs font-semibold shadow-xs cursor-pointer disabled:opacity-50"
                                    disabled={offerSubmitting}
                                  >
                                    {offerSubmitting ? "Submitting..." : "Confirm Decline Offer"}
                                  </button>
                                </div>
                              </div>
                            ) : (
                              <div className="flex flex-col sm:flex-row items-center justify-between gap-4 bg-surface-2 p-4.5 rounded-xl border border-border">
                                <div className="space-y-0.5">
                                  <p className="text-xs font-bold text-text">
                                    Ready to make your decision?
                                  </p>
                                  <p className="text-xs text-text-muted">
                                    Accepting will confirm your employment offer and initiate onboarding paperwork.
                                  </p>
                                </div>

                                <div className="flex items-center gap-3 w-full sm:w-auto">
                                  <button
                                    type="button"
                                    onClick={() => setDecliningOfferMode(true)}
                                    className="w-1/2 sm:w-auto px-4 py-2 rounded-xl border border-border text-xs font-semibold text-text hover:bg-surface cursor-pointer"
                                    disabled={offerSubmitting}
                                  >
                                    Decline Offer
                                  </button>
                                  <button
                                    type="button"
                                    onClick={() => handleOfferDecision("ACCEPT")}
                                    className="w-1/2 sm:w-auto px-6 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-bold shadow-sm shadow-indigo-200 hover:shadow-indigo-300 cursor-pointer flex items-center justify-center gap-1.5 disabled:opacity-50"
                                    disabled={offerSubmitting}
                                  >
                                    <Check className="w-4 h-4 stroke-[2.5]" />
                                    <span>{offerSubmitting ? "Accepting..." : "Accept Offer"}</span>
                                  </button>
                                </div>
                              </div>
                            )}
                          </div>
                        )}

                        {currentOffer.status === "PENDING" && isExpired && (
                          <div className="flex items-start gap-3.5 p-4.5 rounded-xl bg-amber-50 text-amber-900 border border-amber-200 text-xs font-medium">
                            <AlertCircle className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
                            <div>
                              <p className="font-bold text-amber-950">Offer Validity Expired</p>
                              <p className="text-amber-800 text-xs mt-0.5 leading-relaxed">
                                This offer expired on {new Date(currentOffer.expiresAt).toLocaleDateString(undefined, {
                                  day: "numeric",
                                  month: "short",
                                  year: "numeric",
                                  hour: "2-digit",
                                  minute: "2-digit",
                                })} and can no longer be accepted or declined. Please contact your recruiter if you need a new or revised offer.
                              </p>
                            </div>
                          </div>
                        )}

                        {currentOffer.status === "ACCEPTED" && (
                          <div className="flex items-center gap-3.5 p-4.5 rounded-xl bg-emerald-50 text-emerald-900 border border-emerald-200 text-xs font-medium">
                            <CheckCircle2 className="w-5 h-5 text-emerald-600 shrink-0" />
                            <div>
                              <p className="font-bold text-emerald-950 text-xs">Offer Formally Accepted</p>
                              <p className="text-emerald-800 text-[11px] mt-0.5">
                                You accepted this job offer. Our HR onboarding advisor will contact you with paperwork.
                              </p>
                            </div>
                          </div>
                        )}

                        {currentOffer.status === "DECLINED" && (
                          <div className="flex items-start gap-3.5 p-4.5 rounded-xl bg-rose-50 text-rose-900 border border-rose-200 text-xs font-medium">
                            <XCircle className="w-5 h-5 text-rose-600 shrink-0 mt-0.5" />
                            <div className="space-y-1">
                              <p className="font-bold text-rose-950 text-xs">Offer Declined</p>
                              <p className="text-rose-800 text-[11px]">
                                You declined this job offer.
                              </p>
                              {(currentOffer.declineReason || currentOffer.candidateComments) && (
                                <p className="text-rose-900 text-[11px] bg-surface/80 border border-rose-200 rounded-lg p-2 mt-1 italic">
                                  Reason: &quot;{currentOffer.declineReason || currentOffer.candidateComments}&quot;
                                </p>
                              )}
                            </div>
                          </div>
                        )}

                        {currentOffer.status === "WITHDRAWN" && (
                          <div className="flex items-start gap-3.5 p-4.5 rounded-xl bg-surface-2 text-text border border-border text-xs font-medium">
                            <AlertCircle className="w-5 h-5 text-text-muted shrink-0 mt-0.5" />
                            <div>
                              <p className="font-bold text-text text-xs">Offer Withdrawn</p>
                              <p className="text-text-muted text-[11px] mt-0.5">
                                This offer was withdrawn by the hiring team.
                              </p>
                            </div>
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              ) : (
                <div className="rounded-2xl border border-border bg-surface p-8 text-center space-y-3.5 shadow-xs">
                  <div className="w-12 h-12 rounded-xl bg-surface-2 text-text-faint flex items-center justify-center mx-auto ring-4 ring-surface">
                    <Lock className="w-6 h-6" />
                  </div>
                  <div className="space-y-1 max-w-md mx-auto">
                    <h3 className="text-sm font-bold text-text">
                      Offer Round Not Yet Reached
                    </h3>
                    <p className="text-xs text-text-muted leading-relaxed">
                      An official employment offer letter with detailed compensation will be unlocked here once interview rounds are completed and evaluated by the hiring team.
                    </p>
                  </div>
                </div>
              )}
            </div>
          )}

          {/* ─────────────────────────────────────────────────────────
              STAGE 6: CONFIRMED & SELECTED (ONBOARDING & NDA)
              ───────────────────────────────────────────────────────── */}
          {activeStep === 6 && (
            <div className="space-y-6">
              {/* Grand Congratulations Hero Banner */}
              <div className="relative rounded-2xl bg-gradient-to-br from-emerald-900 via-teal-900 to-surface-2 text-white p-7 sm:p-9 shadow-lg shadow-emerald-950/20 overflow-hidden border border-emerald-500/30">
                <div className="absolute top-0 right-0 w-96 h-96 bg-gradient-to-bl from-emerald-400/20 via-teal-300/10 to-transparent pointer-events-none rounded-full blur-3xl" />
                <div className="absolute -bottom-10 -left-10 w-72 h-72 bg-emerald-500/10 pointer-events-none rounded-full blur-2xl" />

                <div className="relative z-10 space-y-5">
                  <div className="flex flex-wrap items-center gap-3">
                    <span className="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold uppercase tracking-wider bg-emerald-500/20 text-emerald-300 border border-emerald-400/30 backdrop-blur-md">
                      <Sparkles className="w-3.5 h-3.5 text-emerald-300" /> Confirmed & Selected
                    </span>
                    <span className="text-xs text-emerald-200/80 font-mono">
                      Requisition: {refCode}
                    </span>
                  </div>

                  <div className="space-y-2 max-w-3xl">
                    <h2 className="text-2xl sm:text-3xl font-black tracking-tight text-white flex items-center gap-2.5">
                      <span>Congratulations, {candidateName}!</span>
                      <span className="text-2xl">🎉</span>
                    </h2>
                    <p className="text-sm sm:text-base text-emerald-100/90 leading-relaxed">
                      You have been formally confirmed and selected for the role of{" "}
                      <span className="font-bold text-white underline decoration-emerald-400/60 underline-offset-4">
                        {application.jobTitle || "Job Position"}
                      </span>
                      . We are thrilled to welcome you to the team!
                    </p>
                  </div>

                  {/* High Visibility Action Callout */}
                  <div className="mt-6 p-5 rounded-xl bg-surface/10 backdrop-blur-md border border-white/15 space-y-3">
                    <div className="flex items-start gap-3.5">
                      <div className="w-10 h-10 rounded-xl bg-emerald-400 text-slate-950 flex items-center justify-center font-bold shrink-0 shadow-sm">
                        <Mail className="w-5 h-5" />
                      </div>
                      <div className="space-y-1">
                        <h3 className="text-sm font-bold text-white flex items-center gap-2">
                          Please Check Your Email Inbox for Official Paperwork
                        </h3>
                        <p className="text-xs text-emerald-100/85 leading-relaxed">
                          Your official signed <strong className="text-white">{isFreelancer ? "Consulting Agreement & Rate Card" : "Job Offer Letter"}</strong>, <strong className="text-white">Non-Disclosure Agreement (NDA)</strong>, and <strong className="text-white">Pre-Onboarding Kit</strong> have been dispatched to:
                        </p>
                        <p className="text-xs font-mono font-bold text-emerald-200 bg-black/30 px-3 py-1.5 rounded-lg inline-block border border-white/10">
                          {user?.email || user?.username || "Your Registered Email Address"}
                        </p>
                      </div>
                    </div>
                  </div>
                </div>
              </div>

              {/* Onboarding Checklist / Next Steps Grid */}
              <div className="rounded-2xl bg-surface border border-border p-6 sm:p-7 shadow-xs space-y-6">
                <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-4 border-b border-border">
                  <div className="flex items-center gap-3">
                    <div className="w-10 h-10 rounded-xl bg-emerald-50 text-emerald-600 flex items-center justify-center font-bold">
                      <FileCheck className="w-5 h-5" />
                    </div>
                    <div>
                      <h3 className="text-sm font-bold text-text">
                        Next Steps in Your Onboarding Journey
                      </h3>
                      <p className="text-xs text-text-muted">
                        Complete the following action items to finalize your joining process.
                      </p>
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => window.print()}
                    className="px-3.5 py-1.5 rounded-xl border border-border bg-surface hover:bg-surface-2 text-text text-xs font-semibold flex items-center justify-center gap-1.5 shadow-2xs transition-colors cursor-pointer shrink-0"
                  >
                    <Download className="w-3.5 h-3.5 text-emerald-600" />
                    <span>Print Journey & Paperwork</span>
                  </button>
                </div>

                <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <div className="p-4.5 rounded-xl border border-border bg-surface-2/50 space-y-2">
                    <div className="flex items-center gap-2.5">
                      <div className="w-7 h-7 rounded-lg bg-indigo-600 text-white flex items-center justify-center text-xs font-bold shadow-2xs">
                        1
                      </div>
                      <h4 className="text-xs font-bold text-text">{isFreelancer ? "Review & E-Sign Consulting Agreement" : "Review & E-Sign Offer Letter"}</h4>
                    </div>
                    <p className="text-xs text-text-muted leading-relaxed pl-9.5">
                      {isFreelancer
                        ? "Open the secure document link sent to your email to digitally review, sign, and accept your formal consulting terms and rate card agreement."
                        : "Open the secure document link sent to your email to digitally review, sign, and accept your formal compensation package and employment terms."}
                    </p>
                  </div>

                  <div className="p-4.5 rounded-xl border border-border bg-surface-2/50 space-y-2">
                    <div className="flex items-center gap-2.5">
                      <div className="w-7 h-7 rounded-lg bg-indigo-600 text-white flex items-center justify-center text-xs font-bold shadow-2xs">
                        2
                      </div>
                      <h4 className="text-xs font-bold text-text">Sign Non-Disclosure Agreement (NDA)</h4>
                    </div>
                    <p className="text-xs text-text-muted leading-relaxed pl-9.5">
                      Review and complete the standard confidentiality and IP assignment document attached with your offer package.
                    </p>
                  </div>

                  <div className="p-4.5 rounded-xl border border-border bg-surface-2/50 space-y-2">
                    <div className="flex items-center gap-2.5">
                      <div className="w-7 h-7 rounded-lg bg-indigo-600 text-white flex items-center justify-center text-xs font-bold shadow-2xs">
                        3
                      </div>
                      <h4 className="text-xs font-bold text-text">KYC & Document Verification</h4>
                    </div>
                    <p className="text-xs text-text-muted leading-relaxed pl-9.5">
                      Submit requested identification proofs (PAN / Aadhaar / Passport), educational marksheets, and previous company relieving letters.
                    </p>
                  </div>

                  <div className="p-4.5 rounded-xl border border-border bg-surface-2/50 space-y-2">
                    <div className="flex items-center gap-2.5">
                      <div className="w-7 h-7 rounded-lg bg-indigo-600 text-white flex items-center justify-center text-xs font-bold shadow-2xs">
                        4
                      </div>
                      <h4 className="text-xs font-bold text-text">Orientation & Day 1 Joining</h4>
                    </div>
                    <p className="text-xs text-text-muted leading-relaxed pl-9.5">
                      {isFreelancer
                        ? "Our talent onboarding coordinator will reach out with project milestone schedules, access credentials, and engagement kickoff details."
                        : "Our HR Onboarding specialist will reach out with your welcome schedule, IT provisioning details, and first-day orientation agenda."}
                    </p>
                  </div>
                </div>

                {/* Candidate & Placement Summary Details */}
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-3.5 pt-2">
                  <div className="bg-surface-2/80 rounded-xl p-4 border border-border">
                    <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                      Confirmed Role
                    </p>
                    <p className="text-xs font-bold text-text mt-1 truncate">
                      {application.jobTitle}
                    </p>
                    <p className="text-[11px] text-text-faint font-mono mt-0.5">{refCode}</p>
                  </div>

                  <div className="bg-surface-2/80 rounded-xl p-4 border border-border">
                    <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                      Placement Status
                    </p>
                    <p className="text-xs font-bold text-emerald-600 mt-1">
                      Confirmed & Selected
                    </p>
                    <p className="text-[11px] text-text-faint mt-0.5">{isFreelancer ? "Freelance / Consulting Engagement" : "Direct Employment"}</p>
                  </div>

                  <div className="bg-surface-2/80 rounded-xl p-4 border border-border">
                    <p className="text-[10px] font-bold uppercase tracking-wider text-text-faint">
                      Documentation Channel
                    </p>
                    <p className="text-xs font-bold text-indigo-700 mt-1 truncate">
                      Email Delivery (Active)
                    </p>
                    <p className="text-[11px] text-text-faint font-mono truncate mt-0.5">{user?.email}</p>
                  </div>
                </div>

                {/* Support & Recruiter Contact */}
                <div className="p-4 rounded-xl bg-surface-2 border border-border text-xs text-text-muted flex items-start gap-3">
                  <Info className="w-4 h-4 text-indigo-600 shrink-0 mt-0.5" />
                  <div className="space-y-0.5">
                    <p className="font-bold text-text">Need assistance or haven't received your email?</p>
                    <p className="leading-relaxed">
                      Please check your email spam/junk folders. If you have questions regarding your start date or required documentation, feel free to contact your dedicated recruiter or email our team at <strong className="text-text">onboarding@handigital.com</strong>.
                    </p>
                  </div>
                </div>
              </div>
            </div>
          )}
        </div>
      </main>
    </div>
  );
}

function Header({ candidateName, email, logout }) {
  const themeContext = useTheme();
  const theme = themeContext?.theme || "dark";
  const toggleTheme = themeContext?.toggle || (() => {});

  return (
    <header className="sticky top-0 z-30 border-b border-border bg-surface/95 backdrop-blur-md px-6 py-3.5 shadow-xs">
      <div className="max-w-6xl mx-auto flex items-center justify-between">
        <div className="flex items-center gap-3.5">
          <Link to="/candidate/dashboard">
            <img src={logo} alt="HAN Digital" className="h-7 w-auto object-contain" />
          </Link>
          <div className="h-5 w-px bg-surface-2" />
          <span className="text-xs font-bold uppercase tracking-wider text-text bg-surface-2 px-2.5 py-1 rounded-md">
            Candidate Portal
          </span>
        </div>

        <div className="flex items-center gap-2.5 sm:gap-4">
          {/* Theme toggle matching CandidateDashboard & ATS */}
          <button
            type="button"
            onClick={toggleTheme}
            title={`Switch to ${theme === "dark" ? "light" : "dark"} mode`}
            className="p-1.5 rounded-xl border border-border bg-surface hover:bg-surface-2 text-text-muted hover:text-text transition-colors cursor-pointer"
          >
            {theme === "dark" ? <Sun className="w-4 h-4 text-amber-400" /> : <Moon className="w-4 h-4 text-indigo-600" />}
          </button>

          <div className="flex items-center gap-3 text-xs bg-surface-2 border border-border px-3 py-1.5 rounded-xl shadow-2xs">
            <div className="w-7 h-7 rounded-full bg-indigo-600 text-white flex items-center justify-center font-bold text-xs shadow-xs">
              {candidateName.charAt(0).toUpperCase()}
            </div>
            <div className="hidden sm:block text-left">
              <p className="font-semibold text-text text-xs leading-tight">
                {candidateName}
              </p>
              <p className="text-text-muted text-[11px] leading-tight font-mono">
                {email}
              </p>
            </div>
          </div>

          <div className="h-5 w-px bg-surface-2 hidden sm:block" />

          <Button
            variant="ghost"
            size="sm"
            icon={LogOut}
            onClick={logout}
            className="text-text-muted hover:text-text hover:bg-surface-2 text-xs font-medium h-8 rounded-xl"
          >
            <span className="hidden sm:inline">Sign Out</span>
          </Button>
        </div>
      </div>
    </header>
  );
}
