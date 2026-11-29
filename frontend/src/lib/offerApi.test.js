// @vitest-environment node
// Node, not jsdom: importing vite.config.js loads esbuild, which rejects jsdom's TextEncoder.
import { describe, it, expect } from "vitest";
import {
  describeOfferError,
  formatOfferSalary,
  toStaffOffer,
  publicOfferErrorMessage,
  respondToPublicOffer,
  toOfferReview,
} from "./offerApi.js";
import { ApiError } from "./api.js";
import viteConfig from "../../vite.config.js";

describe("offerApi", () => {
  it("maps only candidate-facing review fields", () => {
    const mapped = toOfferReview({
      status: "success", message: null,
      data: { candidateName: "A", jobTitle: "J", salary: 1, currency: "INR", status: "PENDING",
        expired: false, actionable: true, tenantId: "t", publicTokenJti: "x", creatorUserId: 1, id: "i" },
    });

    expect(mapped).toMatchObject({ candidateName: "A", jobTitle: "J", status: "PENDING", actionable: true });
    expect(mapped).not.toHaveProperty("tenantId");
    expect(mapped).not.toHaveProperty("publicTokenJti");
    expect(mapped).not.toHaveProperty("creatorUserId");
    expect(mapped).not.toHaveProperty("id");
  });

  it("treats anything but a literal true as not actionable/expired", () => {
    expect(toOfferReview({ data: { actionable: "true", expired: 1 } })).toMatchObject({ actionable: false, expired: false });
  });

  it("refuses to send a decision outside ACCEPT / DECLINE", async () => {
    await expect(respondToPublicOffer("t", "Accepted")).rejects.toThrow(/Unsupported offer decision/);
  });

  it("maps every Phase 5 error code to fixed candidate wording, never the backend message", () => {
    const err = (code) => new ApiError("io.jsonwebtoken.SignatureException: secret detail", 400, null, code);
    expect(publicOfferErrorMessage(err("PUBLIC_TOKEN_INVALID"))).toBe("This offer link is invalid or is no longer available.");
    expect(publicOfferErrorMessage(err("PUBLIC_TOKEN_EXPIRED"))).toBe("This offer link has expired.");
    expect(publicOfferErrorMessage(err("OFFER_WITHDRAWN"))).toBe("This offer has been withdrawn.");
    expect(publicOfferErrorMessage(err("OFFER_ALREADY_RESPONDED"))).toBe("This offer has already been responded to.");
    expect(publicOfferErrorMessage(err("OFFER_EXPIRED"))).toBe("This offer has expired and can no longer be accepted or declined.");
    expect(publicOfferErrorMessage(err("OFFER_NOT_PENDING"))).toMatch(/no longer open/);
    expect(publicOfferErrorMessage(err("SOMETHING_ELSE"))).toMatch(/Something went wrong/);
    expect(publicOfferErrorMessage(new ApiError("Network error", 0))).not.toMatch(/jsonwebtoken|secret/);
  });

  it("drops internal fields from staff offers", () => {
    const staff = toStaffOffer({ id: "o", status: "PENDING", tenantId: "t", creatorUserId: 9, publicTokenJti: "j", jobId: "x" });
    expect(staff).toMatchObject({ id: "o", status: "PENDING" });
    for (const key of ["tenantId", "creatorUserId", "publicTokenJti", "jobId", "candidateId"]) {
      expect(staff).not.toHaveProperty(key);
    }
  });

  it("describes staff errors without raw backend text", () => {
    const err = (status, code, details = []) => new ApiError("java.lang.IllegalStateException at x.y", status, null, code, details);
    expect(describeOfferError(err(400, "VALIDATION_FAILED", ["salary is required", "currency is required"])))
      .toBe("salary is required; currency is required");
    expect(describeOfferError(err(403, "PERMISSION_DENIED"))).toBe("You don't have permission to do this.");
    expect(describeOfferError(err(409, "SOMETHING_NEW"))).toMatch(/conflicts with the offer's current state/);
    expect(describeOfferError(err(500, "INTERNAL_ERROR"))).toMatch(/unavailable/);
    expect(describeOfferError(new ApiError("Network error", 0))).toMatch(/unavailable/);
    for (const code of ["DUPLICATE_OFFER", "APPLICATION_NOT_ELIGIBLE", "EMPLOYMENT_TYPE_MISMATCH", "INVALID_OFFER_TRANSITION"]) {
      expect(describeOfferError(err(409, code))).not.toMatch(/java\.lang/);
    }
  });

  it("formats salary in the offer's own currency without converting it", () => {
    expect(formatOfferSalary(2400000, "INR")).toMatch(/24,00,000/);
    expect(formatOfferSalary(150000.5, "USD")).toMatch(/1,50,000\.5/);
    expect(formatOfferSalary(100, "???")).toBe("??? 100");
  });
});

describe("Vite dev proxy — offer calls go to the API Gateway", () => {
  // Vite no longer decides between Offer Service and the legacy backend: every
  // /api call goes to the gateway, which applies the offer rules (UUID ids,
  // candidateId, X-Offer-Api: java) — see the gateway's OfferRoutingIntegrationTest.
  const proxy = viteConfig.server.proxy;
  const gateway = { target: "http://localhost:8080", changeOrigin: false };
  const route = (url) => {
    const key = Object.keys(proxy).find((k) => url.startsWith(k));
    return proxy[key];
  };

  it.each([
    "/api/v1/offers/public/review?token=abc",
    "/api/v1/offers/public/respond",
    "/api/v1/offers/6c2f1d0e-0000-4000-8000-000000000001/public-link",
    "/api/v1/offers?candidateId=7&page=1&size=100",
    "/api/v1/offers/my-offers/by-application/6c2f1d0e-0000-4000-8000-000000000001",
    "/api/v1/offers",
    "/api/v1/offers?candidate_id=7",
    "/api/v1/offers/employment-types",
    "/api/v1/offers/12/status",
  ])("sends %s to the API Gateway", (url) => {
    expect(route(url)).toEqual(gateway);
  });
});
