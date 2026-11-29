import { api } from "./api.js";
import { applicationStatusLabel } from "./constants.js";

function unwrap(r) {
  if (!r) return null;
  if (r.data !== undefined) {
    if (r.data && typeof r.data === "object" && "data" in r.data) {
      return r.data.data;
    }
    return r.data;
  }
  return r;
}

const PROGRESS_STATUSES = new Set([
  "SCREENING_SELECTED",
  "JD_CONFIRMED",
  "L1_SELECTED",
  "L2_SELECTED",
  "SELECTED",
  "RATE_CARD_ACCEPTED",
  "OFFER_ACCEPTED",
  "ON_BOARDED",
  "MOVED_TO_HRMS",
  "MOVED_TO_FREELANCER",
]);

const HIRED_STATUSES = new Set([
  "OFFER_ACCEPTED",
  "ON_BOARDED",
  "MOVED_TO_HRMS",
  "MOVED_TO_FREELANCER",
]);

function isRejected(status) {
  if (!status) return false;
  return /REJECT|DECLINE|DROP|DUPLICATE|NO_SHOW/i.test(status);
}

function isProgressed(status) {
  return PROGRESS_STATUSES.has(status);
}

function isHired(status) {
  return HIRED_STATUSES.has(status);
}

export const FUNNEL_STAGES = [
  { stage: "Applications", statuses: ["SCREENING"] },
  { stage: "Screening", statuses: ["SCREENING_SELECTED"] },
  { stage: "Hiring Manager Review", statuses: ["HIRING_MANAGER_REVIEW"] },
  { stage: "L1 Interview", statuses: ["L1_SCHEDULE", "L1_FEEDBACK", "L1_SELECTED"] },
  { stage: "L2 Interview", statuses: ["L2_SCHEDULE", "L2_FEEDBACK", "L2_SELECTED"] },
  { stage: "HR / Managerial", statuses: ["HR_ROUND", "MANAGERIAL_ROUND", "NEGOTIATION"] },
  { stage: "Selected", statuses: ["SELECTED", "RATE_CARD_SENT", "RATE_CARD_ACCEPTED"] },
  { stage: "Offer", statuses: ["OFFER_ACCEPTED"] },
  { stage: "Joined", statuses: ["ON_BOARDED", "MOVED_TO_HRMS", "MOVED_TO_FREELANCER"] },
];

const STAGE_LOOKUP = {
  SCREENING: "Screening",
  SCREENING_SELECTED: "Screening",
  SCREEN_REJECTED: "Screening",
  HIRING_MANAGER_REVIEW: "HM Review",
  JD_SHARED: "JD Shared",
  JD_CONFIRMED: "JD Confirmed",
  JD_DECLINED: "JD Declined",
  L1_SCHEDULE: "L1 Interview",
  L1_FEEDBACK: "L1 Interview",
  L1_SELECTED: "L1 Interview",
  L1_REJECTED: "L1 Interview",
  L2_SCHEDULE: "L2 Interview",
  L2_FEEDBACK: "L2 Interview",
  L2_SELECTED: "L2 Interview",
  L2_REJECTED: "L2 Interview",
  HR_ROUND: "HR Round",
  MANAGERIAL_ROUND: "Managerial Round",
  NEGOTIATION: "Negotiation",
  SELECTED: "Selected",
  OFFER_ACCEPTED: "Offer",
  OFFER_REJECTED: "Offer",
  OFFER_DECLINED: "Offer",
  OFFERED_DECLINED: "Offer",
  ON_BOARDED: "Joined",
  MOVED_TO_HRMS: "Joined",
  MOVED_TO_FREELANCER: "Joined",
};

export async function loadRequirementReport(id) {
  const baseRes = await api.get(`/jobs/${id}/report`);
  const baseData = unwrap(baseRes) || baseRes?.data || baseRes;

  if (!baseData || !baseData.job) {
    return baseData;
  }

  // If the backend already provided totals, use them directly
  if (baseData.totals) {
    return baseData;
  }

  // Otherwise, aggregate pipeline totals from Application Service, Offer Service, and Candidate Service
  try {
    const [appsRes, recOptsRes] = await Promise.all([
      api.get(`/applications/by-job/${id}`).catch(() => null),
      api.get("/users/recruiter-options").catch(() => null),
    ]);

    const applications = unwrap(appsRes) || (Array.isArray(appsRes?.data) ? appsRes.data : Array.isArray(appsRes) ? appsRes : null);

    // If applications endpoint did not return an array (e.g. mock test or service offline), return baseData with unavailable list
    if (!Array.isArray(applications)) {
      return baseData;
    }

    const candIds = [...new Set(applications.map((a) => a.candidateId).filter(Boolean))];
    let offerItems = [];
    if (candIds.length > 0) {
      const offerResults = await Promise.all(
        candIds.map((cid) =>
          api.get(`/offers?candidateId=${cid}&page=1&size=50`).catch(() => null)
        )
      );
      const seenOfferIds = new Set();
      for (const res of offerResults) {
        const body = unwrap(res) || (Array.isArray(res?.data) ? res.data : Array.isArray(res) ? res : null);
        const list = body?.items || (Array.isArray(body) ? body : []);
        for (const item of list) {
          if (!item.id || !seenOfferIds.has(item.id)) {
            if (item.id) seenOfferIds.add(item.id);
            if (!item.jobId || item.jobId === id || applications.some((a) => a.id === item.applicationId)) {
              offerItems.push(item);
            }
          }
        }
      }
    }

    const userNames = new Map();
    const opts = recOptsRes?.data?.options || recOptsRes?.options || (Array.isArray(recOptsRes?.data) ? recOptsRes.data : []);
    for (const o of opts) {
      if (o.id && o.name) {
        userNames.set(Number(o.id), o.name);
      }
    }

    const resolveRecruiter = (nameStr, userId) => {
      if (userId && userNames.has(Number(userId))) return userNames.get(Number(userId));
      if (nameStr && !nameStr.startsWith("User #")) return nameStr;
      return nameStr || (userId ? `User #${userId}` : "Unassigned");
    };

    const rawJob = baseData.job || {};
    const recruiters = baseData.recruiters || [];

    const totalCandidates = applications.length;
    const positions = Number(rawJob.numberOfPositions ?? rawJob.no_of_positions) || 0;
    const createdTime = rawJob.createdAt || rawJob.date_created;
    const daysOpen = createdTime
      ? Math.max(0, Math.floor((Date.now() - new Date(createdTime).getTime()) / (1000 * 60 * 60 * 24)))
      : null;

    const screenedApps = applications.filter((a) => a.status !== "SCREENING" && a.status !== "DUPLICATE");
    const screenedCount = screenedApps.length;
    const pendingScreening = applications.filter((a) => a.status === "SCREENING").length;

    const progressedCount = applications.filter((a) => isProgressed(a.status)).length;
    const rejectedCount = applications.filter((a) => isRejected(a.status)).length;
    const hiredCount = applications.filter((a) => isHired(a.status)).length;
    const inPipelineCount = Math.max(0, totalCandidates - rejectedCount - hiredCount);

    const offersMade = offerItems.length;
    const offersPending = offerItems.filter((o) => String(o.status).toUpperCase() === "PENDING").length;
    const offersAccepted = offerItems.filter((o) => String(o.status).toUpperCase() === "ACCEPTED").length;
    const offerAcceptanceRate = offersMade > 0 ? Math.round((offersAccepted / offersMade) * 100) : 0;

    const seatsFilled = Math.max(hiredCount, offersAccepted);
    const seatsRemaining = Math.max(0, positions - seatsFilled);

    const totals = {
      candidates: totalCandidates,
      days_open: daysOpen,
      positions,
      submission_rate: positions > 0 ? Math.round((totalCandidates / positions) * 100) : 0,
      screened: screenedCount,
      screening_rate: totalCandidates > 0 ? Math.round((screenedCount / totalCandidates) * 100) : 0,
      pending_screening: pendingScreening,
      in_pipeline: inPipelineCount,
      progressed: progressedCount,
      rejected: rejectedCount,
      offers_made: offersMade,
      offers_pending: offersPending,
      offers_accepted: offersAccepted,
      offer_acceptance_rate: offerAcceptanceRate,
      filled: seatsFilled,
      remaining: seatsRemaining,
      pipeline_changes: applications.reduce((acc, a) => acc + (a.status !== "SCREENING" ? 2 : 1), 0),
    };

    const funnel = FUNNEL_STAGES.map(({ stage, statuses }) => ({
      stage,
      count: applications.filter((a) => statuses.includes(a.status)).length,
    }));

    const recruiterMap = new Map();
    const assignedIdToName = new Map();
    const assignedNameToKey = new Map();

    for (const r of recruiters) {
      const name = resolveRecruiter(r.name, r.recruiterUserId);
      recruiterMap.set(name, { recruiter: name, total: 0, in_pipeline: 0, progressed: 0, rejected: 0 });
      assignedNameToKey.set(name.toLowerCase(), name);
      if (r.recruiterUserId) {
        assignedIdToName.set(Number(r.recruiterUserId), name);
      }
    }

    for (const a of applications) {
      let matchedName = null;
      if (a.recruiterUserId && assignedIdToName.has(Number(a.recruiterUserId))) {
        matchedName = assignedIdToName.get(Number(a.recruiterUserId));
      } else if (a.recruiter && assignedNameToKey.has(a.recruiter.trim().toLowerCase())) {
        matchedName = assignedNameToKey.get(a.recruiter.trim().toLowerCase());
      } else {
        const resolved = resolveRecruiter(a.recruiter, a.recruiterUserId);
        if (assignedNameToKey.has(resolved.trim().toLowerCase())) {
          matchedName = assignedNameToKey.get(resolved.trim().toLowerCase());
        }
      }

      if (recruiters.length > 0) {
        // If the job has assigned recruiters, only display and attribute to those assigned recruiters
        if (matchedName && recruiterMap.has(matchedName)) {
          const item = recruiterMap.get(matchedName);
          item.total += 1;
          if (isRejected(a.status)) {
            item.rejected += 1;
          } else if (isProgressed(a.status)) {
            item.progressed += 1;
          } else {
            item.in_pipeline += 1;
          }
        }
      } else {
        // Fallback if no recruiters were assigned to the requisition: list who submitted
        const name = matchedName || resolveRecruiter(a.recruiter, a.recruiterUserId);
        if (!recruiterMap.has(name)) {
          recruiterMap.set(name, { recruiter: name, total: 0, in_pipeline: 0, progressed: 0, rejected: 0 });
        }
        const item = recruiterMap.get(name);
        item.total += 1;
        if (isRejected(a.status)) {
          item.rejected += 1;
        } else if (isProgressed(a.status)) {
          item.progressed += 1;
        } else {
          item.in_pipeline += 1;
        }
      }
    }
    const by_recruiter = Array.from(recruiterMap.values());

    const offers = offerItems.map((o) => ({
      id: o.id,
      candidate_name: o.candidateName || `Candidate #${o.candidateId}`,
      amount: o.salary,
      currency: o.currency || "INR",
      status: o.status,
      employment_type: o.employmentType || "FULL_TIME",
      created_by: o.createdByName || (o.creatorUserId ? `User #${o.creatorUserId}` : "—"),
      created_at: o.createdAt,
    }));

    const candMap = new Map();
    if (candIds.length > 0) {
      try {
        const candRes = await api.get(`/candidates/search?ids=${candIds.join(",")}&size=${candIds.length}&page=1`);
        const candItems = unwrap(candRes)?.items || (Array.isArray(candRes?.data) ? candRes.data : []);
        for (const c of candItems) {
          candMap.set(c.id, c);
        }
      } catch {
        // Fallback to application snapshot
      }
    }

    const candidateRoster = applications.map((a) => {
      const c = candMap.get(a.candidateId) || {};
      return {
        id: a.candidateId,
        name: c.name || a.candidateName || `Candidate #${a.candidateId}`,
        email: c.email || "—",
        position: c.position || c.profile || rawJob.title || rawJob.role || "—",
        experience: c.relevantExperience ?? c.experience ?? "—",
        stage: STAGE_LOOKUP[a.status] || a.status || "Screening",
        status: applicationStatusLabel(a.status) || a.status,
        recruiter: resolveRecruiter(a.recruiter, a.recruiterUserId),
        date_created: a.createdAt,
      };
    });

    return {
      ...baseData,
      totals,
      funnel,
      by_recruiter,
      offers,
      candidates: candidateRoster,
      unavailable: [],
    };
  } catch {
    return baseData;
  }
}
