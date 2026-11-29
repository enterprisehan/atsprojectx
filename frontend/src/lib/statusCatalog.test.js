import { describe, it, expect } from "vitest";
import {
  APPLICATION_STATUS_CODES,
  normalizeStatus,
  isKnownStatus,
  funnelStageOf,
  stageIndexOf,
  STAGE,
  isRejected,
  isOnHold,
  isOffer,
  isHired,
  isScreened,
  isInterviewed,
  isOffered,
  isInPipeline,
  boardColumnOf,
  BOARD_COLUMNS,
  rejectionBucket,
  JOB_STATUS_TABS,
  jobHasStatus,
  normalizeJobStatus,
  CANDIDATE_STATUS_TABS,
} from "./statusCatalog.js";

describe("statusCatalog — normalization (null/case/whitespace/separators)", () => {
  it("maps codes, labels, case, spaces and hyphens to the canonical enum name", () => {
    expect(normalizeStatus("L1_SELECTED")).toBe("L1_SELECTED");
    expect(normalizeStatus("l1 selected")).toBe("L1_SELECTED");
    expect(normalizeStatus("  L1-Selected  ")).toBe("L1_SELECTED");
    expect(normalizeStatus("RATE CARD SENT")).toBe("RATE_CARD_SENT");
    expect(normalizeStatus("ON-BOARDED")).toBe("ON_BOARDED");
  });

  it("returns '' for null / undefined / blank without throwing", () => {
    expect(normalizeStatus(null)).toBe("");
    expect(normalizeStatus(undefined)).toBe("");
    expect(normalizeStatus("   ")).toBe("");
    expect(isKnownStatus(null)).toBe(false);
    expect(isKnownStatus("NOT_A_STATUS")).toBe(false);
  });

  it("knows every real ApplicationStatus (37)", () => {
    expect(APPLICATION_STATUS_CODES).toHaveLength(37);
    for (const s of APPLICATION_STATUS_CODES) expect(isKnownStatus(s)).toBe(true);
  });
});

describe("statusCatalog — every status is classified exactly once", () => {
  it("assigns every status a board column, a stage index, and consistent predicates", () => {
    for (const s of APPLICATION_STATUS_CODES) {
      expect(BOARD_COLUMNS).toContain(boardColumnOf(s));
      expect(stageIndexOf(s)).toBeGreaterThanOrEqual(0);
      // predicates never throw and return booleans
      for (const p of [isRejected, isOnHold, isOffer, isHired, isScreened, isInterviewed, isOffered, isInPipeline]) {
        expect(typeof p(s)).toBe("boolean");
      }
    }
  });

  it("predicates are null-safe", () => {
    for (const p of [isRejected, isOnHold, isOffer, isHired, isScreened, isInterviewed, isOffered, boardColumnOf, stageIndexOf, funnelStageOf]) {
      expect(() => p(null)).not.toThrow();
      expect(() => p(undefined)).not.toThrow();
    }
    expect(boardColumnOf(null)).toBe("Screening");
  });
});

describe("statusCatalog — isOffer no longer over-matches", () => {
  it("counts only genuine offer/selected statuses", () => {
    expect(isOffer("SELECTED")).toBe(true);
    expect(isOffer("OFFER_ACCEPTED")).toBe(true);
    expect(isOffer("RATE_CARD_SENT")).toBe(true);
    expect(isOffer("RATE_CARD_ACCEPTED")).toBe(true);
    // The old /OFFER|SELECTED|RATE_CARD/ regex wrongly matched these:
    expect(isOffer("L1_SELECTED")).toBe(false);
    expect(isOffer("L2_SELECTED")).toBe(false);
    expect(isOffer("SCREENING_SELECTED")).toBe(false);
    expect(isOffer("OFFER_REJECTED")).toBe(false);
    expect(isOffer("OFFER_DECLINED")).toBe(false);
    expect(isOffer("OFFERED_DECLINED")).toBe(false);
  });
});

describe("statusCatalog — funnel is monotonic and not inflated", () => {
  // One application in each status: the counts must taper.
  const apps = APPLICATION_STATUS_CODES.map((status) => ({ status }));
  const n = (pred) => apps.filter((a) => pred(a.status)).length;

  it("Applied ≥ Screened ≥ Interviewed ≥ Offered ≥ Hired", () => {
    const applied = apps.length;
    const screened = n(isScreened);
    const interviewed = n(isInterviewed);
    const offered = n(isOffered);
    const hired = n(isHired);
    expect(applied).toBeGreaterThanOrEqual(screened);
    expect(screened).toBeGreaterThanOrEqual(interviewed);
    expect(interviewed).toBeGreaterThanOrEqual(offered);
    expect(offered).toBeGreaterThanOrEqual(hired);
  });

  it("a single hire does not make the still-in-screening apps count as interviewed", () => {
    const sample = [
      { status: "SCREENING" }, { status: "SCREENING" }, { status: "SCREENING" },
      { status: "SCREENING" }, { status: "ON_BOARDED" },
    ];
    // Only the onboarded candidate genuinely reached interview; the 4 in
    // screening do NOT (the old `|| hiredCount > 0` bug counted all 5).
    expect(sample.filter((a) => isInterviewed(a.status)).length).toBe(1);
    expect(sample.filter((a) => a.status === "SCREENING" && isInterviewed(a.status)).length).toBe(0);
    expect(sample.filter((a) => isHired(a.status)).length).toBe(1);
  });

  it("screening-level rejection is not 'interviewed'; an L1 rejection is", () => {
    expect(isInterviewed("SCREEN_REJECTED")).toBe(false);
    expect(isInterviewed("L1_REJECTED")).toBe(true);
    expect(stageIndexOf("L1_REJECTED")).toBe(STAGE.L1);
  });
});

describe("statusCatalog — board columns", () => {
  it("freelancer lifecycle is visible and rejections are not shown active", () => {
    expect(boardColumnOf("NEGOTIATION")).toBe("Interview");
    expect(boardColumnOf("RATE_CARD_SENT")).toBe("Offer / Hired");
    expect(boardColumnOf("RATE_CARD_ACCEPTED")).toBe("Offer / Hired");
    expect(boardColumnOf("ON_BOARDED")).toBe("Offer / Hired");
    expect(boardColumnOf("L1_REJECTED")).toBe("Closed");
    expect(boardColumnOf("OFFER_DECLINED")).toBe("Closed");
    expect(boardColumnOf("HOLD")).toBe("Closed");
    expect(boardColumnOf("SCREENING")).toBe("Screening");
    expect(boardColumnOf("L1_SELECTED")).toBe("Interview");
  });

  it("no real status is dropped — union of columns covers all 37", () => {
    const covered = new Set(APPLICATION_STATUS_CODES.map(boardColumnOf));
    for (const c of covered) expect(BOARD_COLUMNS).toContain(c);
    // every status maps into the known column set
    expect(APPLICATION_STATUS_CODES.every((s) => BOARD_COLUMNS.includes(boardColumnOf(s)))).toBe(true);
  });
});

describe("statusCatalog — rejection buckets", () => {
  it("buckets rejections and returns null for non-rejections", () => {
    expect(rejectionBucket("SCREEN_REJECTED")).toBe("SCREENING REJECTED");
    expect(rejectionBucket("L1_REJECTED")).toBe("L1 REJECTED");
    expect(rejectionBucket("L2_REJECTED")).toBe("L2 REJECTED");
    expect(rejectionBucket("OFFER_DECLINED")).toBe("OTHER REJECTIONS");
    expect(rejectionBucket("SELECTED")).toBeNull();
    expect(rejectionBucket(null)).toBeNull();
  });
});

describe("statusCatalog — job tabs use real JobStatus only", () => {
  it("has no IN_PROGRESS/SOURCING and maps each tab to a real status", () => {
    const statuses = JOB_STATUS_TABS.map((t) => t.status);
    expect(statuses).toContain(null); // All
    expect(statuses).toContain("ACTIVE");
    expect(statuses).toContain("HOLD");
    expect(statuses).toContain("CLOSED");
    expect(statuses).not.toContain("IN_PROGRESS");
    expect(statuses).not.toContain("SOURCING");
  });

  it("jobHasStatus is null-safe and reads both status and job_status", () => {
    expect(jobHasStatus({ status: "ACTIVE" }, "ACTIVE")).toBe(true);
    expect(jobHasStatus({ job_status: "hold" }, "HOLD")).toBe(true);
    expect(jobHasStatus({}, "ACTIVE")).toBe(false);
    expect(jobHasStatus(null, "ACTIVE")).toBe(false);
    expect(normalizeJobStatus("Active")).toBe("ACTIVE");
  });
});

describe("statusCatalog — candidate tabs map to single statuses", () => {
  it("each non-'all' tab is one real ApplicationStatus", () => {
    for (const tab of CANDIDATE_STATUS_TABS) {
      if (tab.status === null) continue;
      expect(isKnownStatus(tab.status)).toBe(true);
    }
    expect(CANDIDATE_STATUS_TABS.find((t) => t.key === "active").status).toBe("SCREENING");
    expect(CANDIDATE_STATUS_TABS.find((t) => t.key === "hired").status).toBe("OFFER_ACCEPTED");
  });
});
