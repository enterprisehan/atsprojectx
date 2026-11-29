import { describe, it, expect, vi, beforeEach } from "vitest";
import {
  getAuditEvents,
  getAuditEventById,
  isSecurityEvent,
  sanitizeDisplayData,
} from "./auditApi.js";
import { api } from "./api.js";

vi.mock("./api.js", () => ({
  api: {
    get: vi.fn(),
  },
}));

describe("auditApi module", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  describe("isSecurityEvent", () => {
    it("identifies security events accurately", () => {
      expect(isSecurityEvent("USER_LOGIN")).toBe(true);
      expect(isSecurityEvent("LOGIN_FAILED")).toBe(true);
      expect(isSecurityEvent("USER_LOGOUT")).toBe(true);
      expect(isSecurityEvent("PASSWORD_CHANGED")).toBe(true);
      expect(isSecurityEvent("OTP_REQUESTED")).toBe(true);
      expect(isSecurityEvent("REFRESH_TOKEN_EXPIRED")).toBe(true);
      expect(isSecurityEvent("TOKEN_REVOKED")).toBe(true);
      expect(isSecurityEvent("REFRESH_TOKEN_ROTATED")).toBe(true);
      expect(isSecurityEvent("PASSWORD_RESET_REQUESTED")).toBe(true);
      expect(isSecurityEvent("OTP_GENERATED")).toBe(true);
      expect(isSecurityEvent("TOKEN_REVOCATION")).toBe(true);
      expect(isSecurityEvent("SESSION_EXPIRED")).toBe(true);
      expect(isSecurityEvent("AUTHENTICATION_FAILED")).toBe(true);
    });

    it("allows business workflow events", () => {
      expect(isSecurityEvent("JOB_CREATED")).toBe(false);
      expect(isSecurityEvent("JOB_PUBLISHED")).toBe(false);
      expect(isSecurityEvent("JOB_CLOSED")).toBe(false);
      expect(isSecurityEvent("JOB_STATUS_CHANGED")).toBe(false);
      expect(isSecurityEvent("CANDIDATE_CREATED")).toBe(false);
      expect(isSecurityEvent("CANDIDATE_UPDATED")).toBe(false);
      expect(isSecurityEvent("APPLICATION_CREATED")).toBe(false);
      expect(isSecurityEvent("APPLICATION_SUBMITTED")).toBe(false);
      expect(isSecurityEvent("APPLICATION_SHORTLISTED")).toBe(false);
      expect(isSecurityEvent("INTERVIEW_SCHEDULED")).toBe(false);
      expect(isSecurityEvent("INTERVIEW_RESCHEDULED")).toBe(false);
      expect(isSecurityEvent("INTERVIEW_CANCELLED")).toBe(false);
      expect(isSecurityEvent("INTERVIEW_FEEDBACK_SUBMITTED")).toBe(false);
      expect(isSecurityEvent("OFFER_CREATED")).toBe(false);
      expect(isSecurityEvent("OFFER_LINK_ISSUED")).toBe(false);
      expect(isSecurityEvent("OFFER_WITHDRAWN")).toBe(false);
      expect(isSecurityEvent("DOCUMENT_UPLOADED")).toBe(false);
      expect(isSecurityEvent("DOCUMENT_ACCESSED")).toBe(false);
    });
  });

  describe("sanitizeDisplayData", () => {
    it("redacts sensitive keys in objects", () => {
      const input = {
        name: "Test User",
        password: "secretpassword",
        authToken: "jwt-12345",
        cookie: "session=xyz",
        sessionSecret: "shh",
        nested: {
          clientCredential: "topsecret",
          normalField: "visible",
        },
      };

      const sanitized = sanitizeDisplayData(input);
      expect(sanitized.name).toBe("Test User");
      expect(sanitized.password).toBe("********");
      expect(sanitized.authToken).toBe("********");
      expect(sanitized.cookie).toBe("********");
      expect(sanitized.sessionSecret).toBe("********");
      expect(sanitized.nested.clientCredential).toBe("********");
      expect(sanitized.nested.normalField).toBe("visible");
    });
  });

  describe("getAuditEvents", () => {
    it("sends an IST date range as the equivalent UTC instants", async () => {
      api.get.mockResolvedValueOnce({ data: [] });

      await getAuditEvents({ from: "2026-11-18T00:00:00+05:30", to: "2026-11-18T23:59:59.999+05:30" });

      const query = new URLSearchParams(api.get.mock.calls[0][0].split("?")[1]);
      expect(query.get("from")).toBe("2026-11-17T18:30:00.000Z");
      expect(query.get("to")).toBe("2026-11-18T18:29:59.999Z");
    });

    it("constructs correct query parameters and filters out security events", async () => {
      const mockBackendResponse = {
        status: "success",
        data: [
          { id: 1, action: "JOB_CREATED", detail: "Created job" },
          { id: 2, action: "USER_LOGIN", detail: "User logged in" },
          { id: 3, action: "OFFER_CREATED", detail: "Drafted offer" },
        ],
      };

      api.get.mockResolvedValueOnce(mockBackendResponse);

      const result = await getAuditEvents({
        action: "JOB_CREATED",
        actor: "Recruiter One",
        sourceService: "job-service",
        limit: 50,
        offset: 0,
      });

      expect(api.get).toHaveBeenCalledWith(
        "/audit?action=JOB_CREATED&actor=Recruiter+One&source_service=job-service&limit=50&offset=0"
      );
      expect(result).toHaveLength(2);
      expect(result[0].action).toBe("JOB_CREATED");
      expect(result[1].action).toBe("OFFER_CREATED");
    });
  });

  describe("getAuditEventById", () => {
    it("fetches single event by ID and sanitizes the output", async () => {
      const mockEvent = {
        data: {
          id: 101,
          event_id: "uuid-101",
          action: "CANDIDATE_CREATED",
          metadata: {
            sensitiveToken: "secret123",
            normalInfo: "public",
          },
        },
      };

      api.get.mockResolvedValueOnce(mockEvent);

      const result = await getAuditEventById("uuid-101");

      expect(api.get).toHaveBeenCalledWith("/audit/uuid-101");
      expect(result.id).toBe(101);
      expect(result.metadata.sensitiveToken).toBe("********");
      expect(result.metadata.normalInfo).toBe("public");
    });
  });
});

