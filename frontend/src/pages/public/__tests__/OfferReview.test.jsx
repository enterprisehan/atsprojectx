import React from "react";
import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import OfferReview from "../OfferReview.jsx";
import { setUnauthorizedHandler } from "../../../lib/api.js";

// Exercises the real offerApi + api.js publicApi against a stubbed fetch, so
// the tests see exactly what goes over the wire. Offer Service Phase 5 contract.

const TOKEN = "header.payload.sig/with+chars";
const REVIEW_URL = `/api/v1/offers/public/review?token=${encodeURIComponent(TOKEN)}`;

function review(overrides = {}) {
  return {
    candidateName: "Asha Candidate",
    jobTitle: "Backend Engineer",
    employmentType: "FULL_TIME",
    salary: 2400000.0,
    currency: "INR",
    status: "PENDING",
    expiresAt: "2026-10-20T18:30:00+05:30",
    expired: false,
    actionable: true,
    acceptedAt: null,
    declinedAt: null,
    createdAt: "2026-10-06T10:00:00+05:30",
    ...overrides,
  };
}

const ok = (data, message = null) => ({ ok: true, status: 200, json: async () => ({ status: "success", message, data }) });
const fail = (status, error, message = "backend text that must not be shown") => ({
  ok: false, status, json: async () => ({ status, error, message, path: "/api/v1/offers/public/review", details: [] }),
});

let fetchMock;
function stubFetch(handler) {
  fetchMock = vi.fn(async (url, init = {}) => handler(String(url), init));
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/offers/review" element={<OfferReview />} />
        <Route path="/login" element={<div>LOGIN PAGE</div>} />
      </Routes>
    </MemoryRouter>
  );
}

const pageUrl = `/offers/review?token=${encodeURIComponent(TOKEN)}`;
const respondCalls = () => fetchMock.mock.calls.filter(([url]) => String(url).endsWith("/offers/public/respond"));

let unauthorized;
beforeEach(() => {
  vi.restoreAllMocks();
  unauthorized = vi.fn();
  setUnauthorizedHandler(unauthorized);
  document.cookie = "auth_csrf=csrf-value; path=/";
});

afterEach(() => {
  vi.unstubAllGlobals();
  setUnauthorizedHandler(null);
  document.cookie = "auth_csrf=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/";
});

describe("OfferReview — loading the offer", () => {
  it("shows a missing-link message and calls no API when the token is absent", () => {
    stubFetch(() => ok(review()));
    renderAt("/offers/review");

    expect(screen.getByText("Link incomplete")).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("treats an empty token as missing", () => {
    stubFetch(() => ok(review()));
    renderAt("/offers/review?token=");

    expect(screen.getByText("Link incomplete")).toBeInTheDocument();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("shows a loading state, then the offer from the backend fields", async () => {
    stubFetch(() => ok(review()));
    renderAt(pageUrl);

    expect(document.querySelector(".animate-pulse")).toBeTruthy();
    expect(await screen.findByRole("heading", { name: /your offer/i })).toBeInTheDocument();
    expect(screen.getAllByText("Asha Candidate").length).toBeGreaterThan(0);
    expect(screen.getAllByText("Backend Engineer").length).toBeGreaterThan(0);
    expect(screen.getByText("Full-time")).toBeInTheDocument();
    expect(screen.getByText(/24,00,000/)).toBeInTheDocument();
    expect(screen.getByText("INR")).toBeInTheDocument();
    expect(screen.getByText(/20 Oct 2026/)).toBeInTheDocument();
    expect(screen.getByTestId("offer-status")).toHaveTextContent("Pending");
  });

  it("calls the public review endpoint with the encoded token and nothing else", async () => {
    stubFetch(() => ok(review()));
    renderAt(`${pageUrl}&candidateId=999&tenantId=evil`);
    await screen.findByRole("heading", { name: /your offer/i });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe(REVIEW_URL);
    expect(init.method).toBe("GET");
    expect(init.body).toBeUndefined();
  });

  it("ignores unexpected backend fields instead of rendering them", async () => {
    stubFetch(() => ok({ ...review(), tenantId: "tenant-secret", publicTokenJti: "jti-secret", creatorUserId: 4242 }));
    renderAt(pageUrl);
    await screen.findByRole("heading", { name: /your offer/i });

    expect(document.body.textContent).not.toMatch(/tenant-secret|jti-secret|4242/);
  });

  it.each([
    ["PUBLIC_TOKEN_INVALID", 400, "This offer link is invalid or is no longer available."],
    ["PUBLIC_TOKEN_EXPIRED", 400, "This offer link has expired."],
    ["PUBLIC_TOKEN_MISSING", 400, /link is incomplete/],
    ["OFFER_WITHDRAWN", 410, "This offer has been withdrawn."],
  ])("shows a clear message for %s without the backend's raw text", async (code, status, text) => {
    stubFetch(() => fail(status, code));
    renderAt(pageUrl);

    expect(await screen.findByText(text)).toBeInTheDocument();
    expect(screen.queryByText(/backend text/)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /try again/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /accept offer/i })).not.toBeInTheDocument();
  });

  it("shows a generic retryable error on a server error, and retries", async () => {
    let calls = 0;
    stubFetch(() => (++calls === 1 ? fail(503, "SERVICE_UNAVAILABLE") : ok(review())));
    renderAt(pageUrl);

    expect(await screen.findByText(/Something went wrong on our side/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: /try again/i }));
    expect(await screen.findByRole("heading", { name: /your offer/i })).toBeInTheDocument();
  });

  it("shows a generic retryable error on a network failure", async () => {
    stubFetch(() => { throw new TypeError("Failed to fetch"); });
    renderAt(pageUrl);

    expect(await screen.findByText(/Something went wrong on our side/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /try again/i })).toBeInTheDocument();
  });
});

describe("OfferReview — actionable vs non-actionable offers", () => {
  it("shows Accept and Decline for an actionable offer", async () => {
    stubFetch(() => ok(review()));
    renderAt(pageUrl);

    expect(await screen.findByRole("button", { name: /accept offer/i })).toBeEnabled();
    expect(screen.getByRole("button", { name: /decline offer/i })).toBeEnabled();
  });

  it("shows an expired offer's details but no actions, and never posts", async () => {
    stubFetch(() => ok(review({ expired: true, actionable: false })));
    renderAt(pageUrl);

    expect(await screen.findByText("This offer has expired and can no longer be accepted or declined.")).toBeInTheDocument();
    expect(screen.getByText(/24,00,000/)).toBeInTheDocument();
    expect(screen.getByTestId("offer-status")).toHaveTextContent("Pending (expired)");
    expect(screen.queryByRole("button", { name: /accept offer/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /decline offer/i })).not.toBeInTheDocument();
    expect(respondCalls()).toHaveLength(0);
  });

  it("an already accepted offer cannot be answered again", async () => {
    stubFetch(() => ok(review({ status: "ACCEPTED", actionable: false, acceptedAt: "2026-10-07T09:00:00+05:30" })));
    renderAt(pageUrl);

    expect(await screen.findByText(/You accepted this offer/)).toBeInTheDocument();
    expect(screen.getByTestId("offer-status")).toHaveTextContent("Accepted");
    expect(screen.queryByRole("button", { name: /accept offer/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /decline offer/i })).not.toBeInTheDocument();
  });

  it("an already declined offer cannot be answered again", async () => {
    stubFetch(() => ok(review({ status: "DECLINED", actionable: false, declinedAt: "2026-10-07T09:00:00+05:30" })));
    renderAt(pageUrl);

    expect(await screen.findByText(/You declined this offer/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /accept offer/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /decline offer/i })).not.toBeInTheDocument();
  });
});

describe("OfferReview — responding", () => {
  it("accept sends exactly { token, decision: ACCEPT } and locks the page", async () => {
    stubFetch((url) =>
      url.endsWith("/respond")
        ? ok(review({ status: "ACCEPTED", actionable: false, acceptedAt: "2026-10-07T09:00:00+05:30" }), "Offer accepted")
        : ok(review()));
    renderAt(pageUrl);

    await userEvent.click(await screen.findByRole("button", { name: /accept offer/i }));

    expect(await screen.findByText("Offer accepted successfully.")).toBeInTheDocument();
    const [[url, init]] = respondCalls();
    expect(url).toBe("/api/v1/offers/public/respond");
    expect(init.method).toBe("POST");
    expect(JSON.parse(init.body)).toEqual({ token: TOKEN, decision: "ACCEPT" });
    expect(screen.getByTestId("offer-status")).toHaveTextContent("Accepted");
    expect(screen.queryByRole("button", { name: /accept offer/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /decline offer/i })).not.toBeInTheDocument();
  });

  it("decline asks for confirmation, then sends exactly { token, decision: DECLINE } and locks the page", async () => {
    stubFetch((url) =>
      url.endsWith("/respond")
        ? ok(review({ status: "DECLINED", actionable: false, declinedAt: "2026-10-07T09:00:00+05:30" }), "Offer declined")
        : ok(review()));
    renderAt(pageUrl);

    await userEvent.click(await screen.findByRole("button", { name: /decline offer/i }));
    expect(respondCalls()).toHaveLength(0);
    await userEvent.click(screen.getByRole("button", { name: /confirm decline/i }));

    expect(await screen.findByText("Offer declined successfully.")).toBeInTheDocument();
    const [[, init]] = respondCalls();
    expect(JSON.parse(init.body)).toEqual({ token: TOKEN, decision: "DECLINE" });
    expect(screen.getByTestId("offer-status")).toHaveTextContent("Declined");
    expect(screen.queryByRole("button", { name: /accept offer|decline offer|confirm decline/i })).not.toBeInTheDocument();
  });

  it("never sends the old status/comments payload or any identity fields", async () => {
    stubFetch((url) => (url.endsWith("/respond") ? ok(review({ status: "ACCEPTED", actionable: false })) : ok(review())));
    renderAt(`${pageUrl}&tenantId=t&candidateId=1&applicationId=a&offerId=o`);

    await userEvent.click(await screen.findByRole("button", { name: /accept offer/i }));
    await screen.findByText("Offer accepted successfully.");

    const body = JSON.parse(respondCalls()[0][1].body);
    expect(Object.keys(body).sort()).toEqual(["decision", "token"]);
    expect(body).not.toHaveProperty("status");
    expect(body).not.toHaveProperty("comments");
    expect(respondCalls()[0][1].body).not.toMatch(/Accepted|Declined/);
  });

  it.each([
    ["OFFER_ALREADY_RESPONDED", 409, "This offer has already been responded to."],
    ["OFFER_EXPIRED", 409, "This offer has expired and can no longer be accepted or declined."],
    ["OFFER_WITHDRAWN", 410, "This offer has been withdrawn."],
    ["PUBLIC_TOKEN_EXPIRED", 400, "This offer link has expired."],
  ])("a %s answer shows its message and removes the actions", async (code, status, text) => {
    stubFetch((url) => (url.endsWith("/respond") ? fail(status, code) : ok(review())));
    renderAt(pageUrl);

    await userEvent.click(await screen.findByRole("button", { name: /accept offer/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(text);
    expect(screen.queryByRole("button", { name: /accept offer/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /decline offer/i })).not.toBeInTheDocument();
  });

  it("a server error while responding keeps the actions available for a retry", async () => {
    stubFetch((url) => (url.endsWith("/respond") ? fail(500, "INTERNAL_ERROR") : ok(review())));
    renderAt(pageUrl);

    await userEvent.click(await screen.findByRole("button", { name: /accept offer/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(/Something went wrong on our side/);
    expect(screen.getByRole("button", { name: /accept offer/i })).toBeEnabled();
  });
});

describe("OfferReview — security", () => {
  it("renders without any login/session provider and never navigates to /login", async () => {
    stubFetch(() => fail(400, "PUBLIC_TOKEN_INVALID"));
    renderAt(pageUrl);

    await screen.findByText("This offer link is invalid or is no longer available.");
    expect(screen.queryByText("LOGIN PAGE")).not.toBeInTheDocument();
  });

  it.each([[400, "PUBLIC_TOKEN_INVALID"], [409, "OFFER_ALREADY_RESPONDED"], [410, "OFFER_WITHDRAWN"], [401, "AUTH_ERROR"]])(
    "a %s from a public endpoint never triggers session refresh or logout",
    async (status, code) => {
      stubFetch((url) => (url.endsWith("/respond") ? fail(status, code) : ok(review())));
      renderAt(pageUrl);

      await userEvent.click(await screen.findByRole("button", { name: /accept offer/i }));
      await screen.findByRole("alert");

      expect(unauthorized).not.toHaveBeenCalled();
      expect(fetchMock.mock.calls.some(([url]) => String(url).includes("/auth/refresh"))).toBe(false);
      expect(screen.queryByText("LOGIN PAGE")).not.toBeInTheDocument();
    }
  );

  it("public calls send no cookies and no CSRF header, and the token is not a Bearer credential", async () => {
    stubFetch((url) => (url.endsWith("/respond") ? ok(review({ status: "ACCEPTED", actionable: false })) : ok(review())));
    renderAt(pageUrl);

    await userEvent.click(await screen.findByRole("button", { name: /accept offer/i }));
    await screen.findByText("Offer accepted successfully.");

    for (const [, init] of fetchMock.mock.calls) {
      expect(init.credentials).toBe("omit");
      const headers = init.headers || {};
      expect(headers).not.toHaveProperty("X-CSRF-Token");
      expect(headers).not.toHaveProperty("Authorization");
    }
  });

  it("never stores the token in localStorage, sessionStorage or cookies", async () => {
    const setItem = vi.spyOn(Storage.prototype, "setItem");
    stubFetch((url) => (url.endsWith("/respond") ? ok(review({ status: "ACCEPTED", actionable: false })) : ok(review())));
    renderAt(pageUrl);

    await userEvent.click(await screen.findByRole("button", { name: /accept offer/i }));
    await screen.findByText("Offer accepted successfully.");

    for (const [key, value] of setItem.mock.calls) {
      expect(`${key}${value}`).not.toContain(TOKEN);
    }
    expect(JSON.stringify({ ...localStorage })).not.toContain(TOKEN);
    expect(JSON.stringify({ ...sessionStorage })).not.toContain(TOKEN);
    expect(document.cookie).not.toContain(encodeURIComponent(TOKEN));
    expect(document.cookie).not.toContain(TOKEN);
  });

  it("does not post twice while a response is in flight", async () => {
    let release;
    stubFetch((url) =>
      url.endsWith("/respond")
        ? new Promise((resolve) => { release = () => resolve(ok(review({ status: "ACCEPTED", actionable: false }))); })
        : ok(review()));
    renderAt(pageUrl);

    const accept = await screen.findByRole("button", { name: /accept offer/i });
    await userEvent.click(accept);
    await waitFor(() => expect(screen.getByRole("button", { name: /decline offer/i })).toBeDisabled());
    await userEvent.click(accept);
    release();

    await screen.findByText("Offer accepted successfully.");
    expect(respondCalls()).toHaveLength(1);
  });
});
