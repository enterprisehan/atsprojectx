import { emit, EVT } from "./events.js";

const SHARED_STORAGE_KEY = "ats_notifications_feed";
const READ_STORAGE_PREFIX = "ats_notifications_read_";

export const NOTIF_TYPE = {
  FEEDBACK_RECEIVED: "FEEDBACK_RECEIVED",
  FEEDBACK_SENT: "FEEDBACK_SENT",
  INTERVIEW_SCHEDULED: "INTERVIEW_SCHEDULED",
  INTERVIEW_CANCELLED: "INTERVIEW_CANCELLED",
  RATE_CARD_ACCEPTED: "RATE_CARD_ACCEPTED",
  RATE_CARD_REVISION: "RATE_CARD_REVISION",
  OFFER_ACCEPTED: "OFFER_ACCEPTED",
  OFFER_DECLINED: "OFFER_DECLINED",
  JD_CONFIRMED: "JD_CONFIRMED",
  JD_DECLINED: "JD_DECLINED",
  LOGISTICS_SUBMITTED: "LOGISTICS_SUBMITTED",
};

function getReadIds(userId) {
  try {
    const raw = localStorage.getItem(`${READ_STORAGE_PREFIX}${userId || "anon"}`);
    return raw ? JSON.parse(raw) : [];
  } catch {
    return [];
  }
}

function saveReadIds(userId, ids) {
  try {
    localStorage.setItem(`${READ_STORAGE_PREFIX}${userId || "anon"}`, JSON.stringify(ids));
  } catch {}
}

export function getAllFeedItems() {
  try {
    const raw = localStorage.getItem(SHARED_STORAGE_KEY);
    if (!raw) return [];
    const list = JSON.parse(raw);
    return Array.isArray(list) ? list : [];
  } catch (err) {
    console.error("Failed to read notifications feed:", err);
    return [];
  }
}

function saveFeedItems(list) {
  try {
    localStorage.setItem(SHARED_STORAGE_KEY, JSON.stringify(list.slice(0, 50)));
    emit(EVT.NOTIFICATIONS);
  } catch (err) {
    console.error("Failed to save notifications feed:", err);
  }
}

/**
 * Returns notifications tailored to the current user:
 * - If current user was the sender: labeled as "Feedback Sent"
 * - If current user is a receiver (recruiter, hiring manager, etc.): labeled as "Feedback Received"
 */
export function getNotificationsForUser(userId) {
  const feed = getAllFeedItems();
  const readIds = new Set(getReadIds(userId));

  return feed.map((item) => {
    const isSender = userId && String(item.senderUserId) === String(userId);
    const read = readIds.has(item.id);

    if (item.type === "FEEDBACK") {
      return {
        ...item,
        type: isSender ? NOTIF_TYPE.FEEDBACK_SENT : NOTIF_TYPE.FEEDBACK_RECEIVED,
        title: isSender ? "Feedback Sent" : "Feedback Received",
        message: isSender
          ? `Scorecard submitted for ${item.candidateName || "Candidate"} (${item.round || "Interview"}) · ${item.recommendationLabel || item.recommendation || ""}`
          : `Scorecard received from ${item.senderName || "Interviewer"} for ${item.candidateName || "Candidate"} (${item.round || "Interview"}) · ${item.recommendationLabel || item.recommendation || ""}`,
        targetRoute: "/my-interviews",
        read,
      };
    }

    if (item.type === "RATE_CARD") {
      const isAccept = item.decision === "ACCEPT";
      return {
        ...item,
        type: isAccept ? NOTIF_TYPE.RATE_CARD_ACCEPTED : NOTIF_TYPE.RATE_CARD_REVISION,
        title: isAccept ? "Rate Card Accepted" : "Rate Card Revision Requested",
        message: isAccept
          ? `${item.candidateName || "Candidate"} accepted the consulting rate card for ${item.role || "the role"}.`
          : `${item.candidateName || "Candidate"} requested terms revision for ${item.role || "the role"}.${item.comments ? ` Notes: "${item.comments}"` : ""}`,
        targetRoute: "/rate-cards",
        read,
      };
    }

    if (item.type === "OFFER") {
      const isAccept = item.decision === "ACCEPT";
      return {
        ...item,
        type: isAccept ? NOTIF_TYPE.OFFER_ACCEPTED : NOTIF_TYPE.OFFER_DECLINED,
        title: isAccept ? "Job Offer Accepted" : "Job Offer Declined",
        message: isAccept
          ? `🎉 ${item.candidateName || "Candidate"} accepted the employment offer for ${item.jobTitle || "the position"}.`
          : `${item.candidateName || "Candidate"} declined the employment offer for ${item.jobTitle || "the position"}.${item.comments ? ` Reason: "${item.comments}"` : ""}`,
        targetRoute: "/candidates",
        read,
      };
    }

    if (item.type === "JD") {
      const isConfirmed = !!item.confirmed;
      return {
        ...item,
        type: isConfirmed ? NOTIF_TYPE.JD_CONFIRMED : NOTIF_TYPE.JD_DECLINED,
        title: isConfirmed ? "Job Specs Confirmed" : "Job Specs Declined",
        message: isConfirmed
          ? `✓ ${item.candidateName || "Candidate"} reviewed and accepted the job specifications for ${item.jobTitle || "the role"}.`
          : `${item.candidateName || "Candidate"} declined the job specifications for ${item.jobTitle || "the role"}.${item.comments ? ` Note: "${item.comments}"` : ""}`,
        targetRoute: "/candidates",
        read,
      };
    }

    if (item.type === "LOGISTICS") {
      return {
        ...item,
        type: NOTIF_TYPE.LOGISTICS_SUBMITTED,
        title: "Logistics Details Submitted",
        message: `📋 ${item.candidateName || "Candidate"} submitted onboarding logistics details for ${item.jobTitle || "the role"}.`,
        targetRoute: "/candidates",
        read,
      };
    }

    if (item.type === "INTERVIEW_CANCELLED") {
      return {
        ...item,
        type: NOTIF_TYPE.INTERVIEW_CANCELLED,
        title: "Interview Cancelled",
        message: `Interview round (${item.round || "Session"}) for ${item.candidateName || "Candidate"} was cancelled.${item.reason ? ` Reason: ${item.reason}` : ""}`,
        targetRoute: "/my-interviews",
        read,
      };
    }

    return {
      ...item,
      targetRoute: item.targetRoute || "/candidates",
      read,
    };
  });
}

/**
 * Records a feedback submission/update event.
 */
export function recordFeedbackNotification({
  senderUserId,
  senderName,
  candidateName,
  candidateId,
  round,
  recommendation,
  recommendationLabel,
  interviewId,
}) {
  const item = {
    id: `notif-fb-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    type: "FEEDBACK",
    senderUserId,
    senderName: senderName || "Interviewer",
    candidateName: candidateName || "Candidate",
    candidateId,
    round: round || "Interview",
    recommendation,
    recommendationLabel: recommendationLabel || recommendation,
    interviewId,
    timestamp: new Date().toISOString(),
  };

  const current = getAllFeedItems();
  saveFeedItems([item, ...current]);
  return item;
}

/**
 * Records a candidate rate card decision event (ACCEPT / REQUEST_REVISION).
 */
export function recordRateCardDecisionNotification({
  candidateName,
  candidateId,
  decision,
  role,
  comments,
}) {
  const item = {
    id: `notif-rc-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    type: "RATE_CARD",
    candidateName: candidateName || "Candidate",
    candidateId,
    decision,
    role: role || "Freelancer",
    comments: comments || "",
    timestamp: new Date().toISOString(),
  };

  const current = getAllFeedItems();
  saveFeedItems([item, ...current]);
  return item;
}

/**
 * Records a candidate job offer decision event (ACCEPT / DECLINE).
 */
export function recordOfferDecisionNotification({
  candidateName,
  candidateId,
  decision,
  jobTitle,
  comments,
}) {
  const item = {
    id: `notif-off-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    type: "OFFER",
    candidateName: candidateName || "Candidate",
    candidateId,
    decision,
    jobTitle: jobTitle || "Position",
    comments: comments || "",
    timestamp: new Date().toISOString(),
  };

  const current = getAllFeedItems();
  saveFeedItems([item, ...current]);
  return item;
}

/**
 * Records an interview cancellation event.
 */
export function recordInterviewCancelledNotification({
  candidateName,
  candidateId,
  round,
  reason,
}) {
  const item = {
    id: `notif-canc-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    type: "INTERVIEW_CANCELLED",
    candidateName: candidateName || "Candidate",
    candidateId,
    round: round || "Interview",
    reason: reason || "",
    timestamp: new Date().toISOString(),
  };

  const current = getAllFeedItems();
  saveFeedItems([item, ...current]);
  return item;
}

/**
 * Records a candidate JD confirmation/decline decision.
 */
export function recordJdDecisionNotification({
  candidateName,
  candidateId,
  confirmed,
  jobTitle,
  comments,
}) {
  const item = {
    id: `notif-jd-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    type: "JD",
    candidateName: candidateName || "Candidate",
    candidateId,
    confirmed: !!confirmed,
    jobTitle: jobTitle || "the role",
    comments: comments || "",
    timestamp: new Date().toISOString(),
  };

  const current = getAllFeedItems();
  saveFeedItems([item, ...current]);
  return item;
}

/**
 * Records candidate logistics form submission event.
 */
export function recordLogisticsSubmittedNotification({
  candidateName,
  candidateId,
  jobTitle,
}) {
  const item = {
    id: `notif-log-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
    type: "LOGISTICS",
    candidateName: candidateName || "Candidate",
    candidateId,
    jobTitle: jobTitle || "the role",
    timestamp: new Date().toISOString(),
  };

  const current = getAllFeedItems();
  saveFeedItems([item, ...current]);
  return item;
}

export function markAsRead(userId, notificationId) {
  const readIds = new Set(getReadIds(userId));
  readIds.add(notificationId);
  saveReadIds(userId, Array.from(readIds));
  emit(EVT.NOTIFICATIONS);
}

export function markAllAsRead(userId) {
  const feed = getAllFeedItems();
  const readIds = feed.map((f) => f.id);
  saveReadIds(userId, readIds);
  emit(EVT.NOTIFICATIONS);
}

export function getUnreadCount(userId) {
  const list = getNotificationsForUser(userId);
  return list.filter((n) => !n.read).length;
}
