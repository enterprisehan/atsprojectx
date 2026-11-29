import React from "react";
import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import RateCardReview from "../RateCardReview.jsx";
import * as candidateApi from "../../../lib/candidateApi.js";
import { ApiError } from "../../../lib/api.js";

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/rate-card/:token" element={<RateCardReview />} />
        <Route path="/rate-cards/review" element={<RateCardReview />} />
      </Routes>
    </MemoryRouter>
  );
}

beforeEach(() => {
  vi.restoreAllMocks();
});

afterEach(() => {
  vi.unstubAllGlobals();
});

// The real contract: getRateCard -> getPublicRateCardReview -> publicApi.get(...).then(unwrap)
// resolves to the offer-service PublicRateCardReviewResponse record itself (camelCase),
// NOT to an { data } wrapper.
const baseCard = {
  role: "Annotator",
  project: "Batch QA",
  employmentType: "FREELANCER",
  billingType: "HOURLY",
  currency: "INR",
  rate: 500.0,
  startDate: "2026-09-01",
  endDate: "2026-12-31",
  maxHours: 160,
  notes: null,
  status: "SENT",
  version: 1,
  expiresAt: "2026-12-01T00:00:00Z",
  expired: false,
  actionable: true,
  acceptedAt: null,
  revisionNotes: null,
  withdrawnReason: null,
  createdAt: "2026-08-20T10:00:00Z",
};

describe("RateCardReview", () => {
  it("shows a loading state before the token resolves", () => {
    vi.spyOn(candidateApi, "getRateCard").mockReturnValue(new Promise(() => {}));
    renderAt("/rate-card/abc");
    expect(document.querySelector(".animate-pulse")).toBeTruthy();
  });

  it("renders the actual (already unwrapped, camelCase) review response with accept/revision actions", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue(baseCard);
    renderAt("/rate-card/abc");

    expect(await screen.findByText(/Your rate card/i)).toBeInTheDocument();
    // Billing type + rate
    expect(screen.getByText(/INR 500 \/ hourly/i)).toBeInTheDocument();
    // Hours + dates when supplied
    expect(screen.getByText("Max hours")).toBeInTheDocument();
    expect(screen.getByText("160")).toBeInTheDocument();
    expect(screen.getByText("Start date")).toBeInTheDocument();
    expect(screen.getByText("End date")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /^accept$/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /request revision/i })).toBeInTheDocument();
    // No editable commercial fields — only actions.
    expect(document.querySelectorAll("input")).toHaveLength(0);
  });

  it("omits hours and dates when the response does not supply them (e.g. FIXED billing)", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue({
      ...baseCard,
      billingType: "FIXED",
      maxHours: null,
      startDate: null,
      endDate: null,
    });
    renderAt("/rate-card/abc");

    expect(await screen.findByText(/INR 500 \/ fixed/i)).toBeInTheDocument();
    expect(screen.queryByText("Max hours")).not.toBeInTheDocument();
    expect(screen.queryByText("Start date")).not.toBeInTheDocument();
    expect(screen.queryByText("End date")).not.toBeInTheDocument();
  });

  it("reads the token from the ?token= query route as well", async () => {
    const get = vi.spyOn(candidateApi, "getRateCard").mockResolvedValue(baseCard);
    renderAt("/rate-cards/review?token=qtok");

    expect(await screen.findByText(/Your rate card/i)).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("qtok");
  });

  it("shows an invalid/expired-token message", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockRejectedValue(
      new ApiError("This rate-card link is invalid or has expired.", 404)
    );
    renderAt("/rate-card/bad");

    expect(await screen.findByText(/This link isn't valid/i)).toBeInTheDocument();
  });

  it("does not crash when the API resolves an empty payload", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue(null);
    renderAt("/rate-card/abc");

    expect(await screen.findByText(/This link isn't valid/i)).toBeInTheDocument();
  });

  it("shows an already-accepted terminal state without actions", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue({ ...baseCard, status: "ACCEPTED" });
    renderAt("/rate-card/abc");

    expect(await screen.findByText(/Rate card accepted/i)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /^accept$/i })).not.toBeInTheDocument();
  });

  it("shows a revision-already-requested terminal state", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue({ ...baseCard, status: "REVISION_REQUESTED" });
    renderAt("/rate-card/abc");

    expect(await screen.findByText(/Revision requested/i)).toBeInTheDocument();
  });

  it("shows a superseded/withdrawn terminal state", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue({ ...baseCard, status: "WITHDRAWN" });
    renderAt("/rate-card/abc");

    expect(await screen.findByText(/no longer active/i)).toBeInTheDocument();
  });

  it("requires notes before requesting a revision", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue(baseCard);
    const revise = vi.spyOn(candidateApi, "requestRateCardRevision").mockResolvedValue({});
    renderAt("/rate-card/abc");

    await userEvent.click(await screen.findByRole("button", { name: /request revision/i }));
    await userEvent.click(screen.getByRole("button", { name: /submit request/i }));

    expect(await screen.findByText(/describe what you'd like changed/i)).toBeInTheDocument();
    expect(revise).not.toHaveBeenCalled();
  });

  it("submits a revision request with the notes", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue(baseCard);
    const revise = vi.spyOn(candidateApi, "requestRateCardRevision").mockResolvedValue({});
    renderAt("/rate-card/abc");

    await userEvent.click(await screen.findByRole("button", { name: /request revision/i }));
    await userEvent.type(screen.getByPlaceholderText(/describe the revision/i), "Please raise the rate");
    await userEvent.click(screen.getByRole("button", { name: /submit request/i }));

    expect(await screen.findByText(/Revision requested/i)).toBeInTheDocument();
    expect(revise).toHaveBeenCalledWith("abc", "Please raise the rate");
  });

  it("accepts and prevents duplicate submission", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue(baseCard);
    const accept = vi.spyOn(candidateApi, "acceptRateCard").mockResolvedValue({});
    renderAt("/rate-card/abc");

    await userEvent.click(await screen.findByRole("button", { name: /^accept$/i }));

    expect(await screen.findByText(/Rate card accepted/i)).toBeInTheDocument();
    expect(accept).toHaveBeenCalledWith("abc");
    expect(screen.queryByRole("button", { name: /^accept$/i })).not.toBeInTheDocument();
  });

  it("shows a network-failure message without crashing", async () => {
    vi.spyOn(candidateApi, "getRateCard").mockResolvedValue(baseCard);
    vi.spyOn(candidateApi, "acceptRateCard").mockRejectedValue(new ApiError("Network error — is the API running?", 0));
    renderAt("/rate-card/abc");

    await userEvent.click(await screen.findByRole("button", { name: /^accept$/i }));

    expect(await screen.findByText(/Network error/i)).toBeInTheDocument();
  });
});

// End-to-end through the real helper chain: only `fetch` is stubbed, returning the
// offer-service ApiResponse envelope exactly as the backend serialises it.
describe("RateCardReview — real public API contract (fetch-level)", () => {
  function jsonResponse(status, body) {
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: { get: () => null },
      json: async () => body,
    };
  }

  it("renders from the { status, message, data } envelope and uses a session-less public request", async () => {
    const fetchMock = vi.fn(async () => jsonResponse(200, { status: "success", message: "OK", data: baseCard }));
    vi.stubGlobal("fetch", fetchMock);
    renderAt("/rate-card/tok123");

    expect(await screen.findByText(/Your rate card/i)).toBeInTheDocument();
    expect(screen.getByText(/INR 500 \/ hourly/i)).toBeInTheDocument();
    expect(screen.getByText("160")).toBeInTheDocument();

    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toContain("/rate-cards/public/review?token=tok123");
    // Token is the sole credential — no staff cookies, no CSRF header.
    expect(init.credentials).toBe("omit");
    expect(init.headers?.["X-CSRF-Token"]).toBeUndefined();
  });

  it("posts ACCEPT for the token through the public respond endpoint", async () => {
    const fetchMock = vi.fn(async (url) =>
      url.includes("/public/respond")
        ? jsonResponse(200, { status: "success", message: "OK", data: { ...baseCard, status: "ACCEPTED" } })
        : jsonResponse(200, { status: "success", message: "OK", data: baseCard })
    );
    vi.stubGlobal("fetch", fetchMock);
    renderAt("/rate-card/tok123");

    await userEvent.click(await screen.findByRole("button", { name: /^accept$/i }));
    expect(await screen.findByText(/Rate card accepted/i)).toBeInTheDocument();

    const respondCall = fetchMock.mock.calls.find(([u]) => u.includes("/rate-cards/public/respond"));
    expect(respondCall).toBeTruthy();
    expect(respondCall[1].method).toBe("POST");
    expect(respondCall[1].credentials).toBe("omit");
    expect(JSON.parse(respondCall[1].body)).toMatchObject({ token: "tok123", decision: "ACCEPT" });
  });

  it("shows the invalid-link state when the backend rejects the token", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => jsonResponse(404, { status: "error", message: "This rate-card link is invalid or has expired." }))
    );
    renderAt("/rate-card/expired");

    expect(await screen.findByText(/This link isn't valid/i)).toBeInTheDocument();
  });
});
