import React from "react";
import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import JavaOffersSection from "./JavaOffersSection.jsx";
import { ToastProvider } from "../../state/ToastContext.jsx";
import { setUnauthorizedHandler } from "../../lib/api.js";

// Real offerApi / interviewApi / api.js against a stubbed fetch: the tests see
// exactly what would go over the wire to the Offer Service (and nothing else).

const PENDING_ID = "6c2f1d0e-0000-4000-8000-000000000001";
const ACCEPTED_ID = "6c2f1d0e-0000-4000-8000-000000000002";
const NEW_ID = "6c2f1d0e-0000-4000-8000-000000000003";
const REVIEW_URL = "http://localhost:5173/offers/review?token=eyJhbGciOiJIUzI1NiJ9.payload.sig";
const LIST_URL = "/api/v1/offers?candidateId=7&page=1&size=100";

function offer(id, status, overrides = {}) {
  return {
    id, applicationId: "app-sel", candidateId: 7, jobId: "job-1", creatorUserId: 20, createdByName: "hr.user",
    tenantId: "tenant-secret", publicTokenJti: "jti-secret",
    candidateName: "Priya S", jobTitle: "Backend Engineer", employmentType: "FULL_TIME",
    salary: 1800000, currency: "INR", status, expiresAt: "2099-10-20T18:30:00+05:30",
    acceptedAt: null, declinedAt: null, withdrawnAt: null,
    createdAt: "2026-10-06T10:00:00+05:30", updatedAt: "2026-10-06T10:00:00+05:30",
    ...overrides,
  };
}

const ok = (data, status = 200) => ({ ok: true, status, json: async () => ({ status: "success", message: null, data }) });
const bare = (data) => ({ ok: true, status: 200, json: async () => data });
const fail = (status, error, details = []) => ({
  ok: false, status, json: async () => ({ status, error, message: "raw backend text", path: "/x", details }),
});

let offers;
let routes; // extra per-test handlers: (url, init) => response | undefined
let fetchMock;

function defaultRoute(url, init) {
  const method = init.method || "GET";
  if (url === LIST_URL && method === "GET") return ok({ items: offers, total: offers.length, page: 1, size: 100, pages: 1 });
  if (url === `/api/v1/offers/${PENDING_ID}/public-link` && method === "POST") {
    return ok({ offerId: PENDING_ID, reviewUrl: REVIEW_URL, linkExpiresAt: "2026-10-20T10:00:00+05:30" });
  }
  if (url === "/api/v1/applications/by-candidate/7") {
    return ok([
      { id: "app-sel", candidateId: 7, jobId: "job-1", status: "SELECTED", duplicate: false },
      { id: "app-scr", candidateId: 7, jobId: "job-2", status: "SCREENING", duplicate: false },
    ]);
  }
  // V20: Create Offer offers the tenant's configured currencies.
  if (url === "/api/v1/jobs/option-categories") return ok([{ code: "CURRENCY", label: "Currencies", attributeSchema: {} }]);
  if (url.startsWith("/api/v1/jobs/options")) {
    return ok({ CURRENCY: [{ code: "INR", label: "INR", active: true, attributes: { symbol: "₹" } },
      { code: "USD", label: "USD", active: true, attributes: { symbol: "$" } }] });
  }
  if (url === "/api/v1/jobs/job-1") return bare({ id: "job-1", title: "Backend Engineer", employmentType: "FULL_TIME" });
  if (url === "/api/v1/jobs/job-2") return bare({ id: "job-2", title: "QA Analyst", employmentType: "CONTRACT" });
  return fail(404, "NOT_FOUND");
}

beforeEach(() => {
  vi.restoreAllMocks();
  offers = [offer(PENDING_ID, "PENDING"), offer(ACCEPTED_ID, "ACCEPTED", { acceptedAt: "2026-10-07T09:00:00+05:30" })];
  routes = [];
  fetchMock = vi.fn(async (url, init = {}) => {
    for (const route of routes) {
      const r = route(String(url), init);
      if (r) return r;
    }
    return defaultRoute(String(url), init);
  });
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  vi.unstubAllGlobals();
  setUnauthorizedHandler(null);
  document.cookie = "auth_csrf=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/";
});

function renderSection(props = {}) {
  return render(
    <ToastProvider>
      <JavaOffersSection candidateId={7} {...props} />
    </ToastProvider>
  );
}

const calls = (pred) => fetchMock.mock.calls.filter(([url, init = {}]) => pred(String(url), init.method || "GET"));
const rowFor = async (status) =>
  (await screen.findAllByTestId("java-offer")).find((row) => within(row).queryByText(status));

// ================================================================== LIST

describe("JavaOffersSection — list", () => {
  it("lists the candidate's Offer Service offers by camelCase candidateId", async () => {
    renderSection();

    expect(await screen.findAllByTestId("java-offer")).toHaveLength(2);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe(LIST_URL);
    expect(init.credentials).toBe("same-origin");
    expect(calls((u) => u.includes("candidate_id"))).toHaveLength(0);
  });

  it("renders Java status values, salary, type, expiry and created date — not internal fields", async () => {
    offers = [
      offer(PENDING_ID, "PENDING"),
      offer(ACCEPTED_ID, "ACCEPTED"),
      offer(NEW_ID, "DECLINED", { employmentType: "FREELANCER" }),
      offer("6c2f1d0e-0000-4000-8000-000000000004", "WITHDRAWN"),
    ];
    renderSection();
    await screen.findAllByTestId("java-offer");

    for (const label of ["Pending", "Accepted", "Declined", "Withdrawn"]) {
      expect(screen.getByText(label)).toBeInTheDocument();
    }
    expect(screen.getAllByText(/18,00,000/)).toHaveLength(4);
    expect(screen.getByText("Freelancer")).toBeInTheDocument();
    expect(screen.getAllByText(/Expires 20 Oct 2099/).length).toBeGreaterThan(0);
    expect(screen.getAllByText(/Created 6 Oct 2026/).length).toBeGreaterThan(0);
    expect(document.body.textContent).not.toMatch(/tenant-secret|jti-secret/);
  });

  it("marks a PENDING offer past its expiry as expired without inventing a status", async () => {
    offers = [offer(PENDING_ID, "PENDING", { expiresAt: "2020-01-01T10:00:00+05:30" })];
    renderSection();
    const row = (await screen.findAllByTestId("java-offer"))[0];

    expect(within(row).getByText("Pending")).toBeInTheDocument();
    expect(within(row).getByText("Expired")).toBeInTheDocument();
    expect(within(row).queryByRole("button", { name: /generate review link/i })).not.toBeInTheDocument();
    expect(within(row).getByRole("button", { name: /withdraw/i })).toBeInTheDocument();
  });

  it("tolerates the Offer Service being unavailable", async () => {
    routes.push(() => fail(503, "SERVICE_UNAVAILABLE"));
    renderSection();

    expect(await screen.findByText("Offer Service offers could not be loaded.")).toBeInTheDocument();
  });

  it("displays client name when passed to JavaOffersSection", async () => {
    offers = [offer(PENDING_ID, "PENDING")];
    render(
      <ToastProvider>
        <JavaOffersSection candidateId={7} client="Google" />
      </ToastProvider>
    );
    await screen.findAllByTestId("java-offer");
    expect(screen.getByText(/Google/)).toBeInTheDocument();
  });
});

// ======================================================== CANDIDATE PORTAL HANDLING
describe("JavaOffersSection — candidate portal handling", () => {
  it("does not render Generate Review Link button since candidate portal handles accept and decline", async () => {
    renderSection();
    await screen.findAllByTestId("java-offer");

    expect(screen.queryByRole("button", { name: /generate review link/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /regenerate review link/i })).not.toBeInTheDocument();
  });
});

// ================================================================ DETAIL

describe("JavaOffersSection — details", () => {
  it("opens a detail view read fresh from GET /offers/{id}, showing only returned fields", async () => {
    routes.push((url) =>
      url === `/api/v1/offers/${ACCEPTED_ID}`
        ? ok(offer(ACCEPTED_ID, "ACCEPTED", { acceptedAt: "2026-10-07T09:00:00+05:30" }))
        : undefined);
    renderSection();

    const row = await rowFor("Accepted");
    await userEvent.click(within(row).getByRole("button", { name: /details/i }));

    const details = await screen.findByLabelText("Offer details");
    expect(calls((u) => u === `/api/v1/offers/${ACCEPTED_ID}`)).toHaveLength(1);
    for (const text of ["Priya S", "Backend Engineer", "INR", "Full-time"]) {
      expect(within(details).getByText(text)).toBeInTheDocument();
    }
    expect(within(details).getByText("Accepted", { selector: "dd" })).toBeInTheDocument();
    expect(within(details).getByText(/18,00,000/)).toBeInTheDocument();
    expect(within(details).getByText("Accepted", { selector: "dt" })).toBeInTheDocument();
    expect(within(details).queryByText("Declined", { selector: "dt" })).not.toBeInTheDocument();
    expect(within(details).queryByText("Withdrawn", { selector: "dt" })).not.toBeInTheDocument();
    expect(details.textContent).not.toMatch(/tenant-secret|jti-secret|hr\.user/);
  });

  it.each([
    [403, "PERMISSION_DENIED", "You don't have permission to do this."],
    [404, "OFFER_NOT_FOUND", /could not be found/],
  ])("a %s on details shows a clear message", async (status, code, text) => {
    routes.push((url) => (url === `/api/v1/offers/${PENDING_ID}` ? fail(status, code) : undefined));
    renderSection();

    const row = await rowFor("Pending");
    await userEvent.click(within(row).getByRole("button", { name: /details/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(text);
  });
});

// ============================================================== WITHDRAW

describe("JavaOffersSection — withdraw", () => {
  it("shows Withdraw only on PENDING offers", async () => {
    renderSection();
    await screen.findAllByTestId("java-offer");

    expect(screen.getAllByRole("button", { name: /^withdraw$/i })).toHaveLength(1);
    const accepted = await rowFor("Accepted");
    expect(within(accepted).queryByRole("button", { name: /withdraw/i })).not.toBeInTheDocument();
  });

  it("asks for confirmation, and cancelling calls nothing", async () => {
    renderSection();
    await userEvent.click(await screen.findByRole("button", { name: /^withdraw$/i }));

    expect(screen.getByText("Withdraw offer?")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: /cancel/i }));

    expect(screen.queryByText("Withdraw offer?")).not.toBeInTheDocument();
    expect(calls((u, m) => m === "PATCH")).toHaveLength(0);
  });

  it("confirming PATCHes /offers/{id}/withdraw, then shows the backend's WITHDRAWN state", async () => {
    document.cookie = "auth_csrf=csrf-value; path=/";
    routes.push((url, init) => {
      if (url === `/api/v1/offers/${PENDING_ID}/withdraw` && init.method === "PATCH") {
        offers = [offer(PENDING_ID, "WITHDRAWN", { withdrawnAt: "2026-10-07T09:00:00+05:30" }), offers[1]];
        return ok(offers[0]);
      }
      return undefined;
    });
    renderSection();

    await userEvent.click(await screen.findByRole("button", { name: /^withdraw$/i }));
    await userEvent.click(screen.getByRole("button", { name: /withdraw offer/i }));

    expect(await screen.findByText("Offer withdrawn")).toBeInTheDocument();
    await waitFor(() => expect(screen.getByText("Withdrawn")).toBeInTheDocument());
    expect(screen.queryByRole("button", { name: /^withdraw$/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /generate review link/i })).not.toBeInTheDocument();

    const [[, init]] = calls((u, m) => m === "PATCH");
    expect(init.headers["X-CSRF-Token"]).toBe("csrf-value");
    expect(init.body).toBeUndefined();
    // No application status change and no legacy offer endpoint.
    expect(calls((u) => u.includes("/applications"))).toHaveLength(0);
    expect(calls((u) => /\/status|\/onboard|candidate_id/.test(u))).toHaveLength(0);
    expect(calls((u) => u === LIST_URL).length).toBeGreaterThanOrEqual(2);
  });

  it("a lifecycle conflict shows a friendly message and the backend's current state", async () => {
    routes.push((url, init) => {
      if (init.method === "PATCH") {
        offers = [offer(PENDING_ID, "ACCEPTED"), offers[1]];
        return fail(409, "INVALID_OFFER_TRANSITION");
      }
      return undefined;
    });
    renderSection();

    await userEvent.click(await screen.findByRole("button", { name: /^withdraw$/i }));
    await userEvent.click(screen.getByRole("button", { name: /withdraw offer/i }));

    expect(await screen.findByText("This offer is no longer pending, so it can't be withdrawn.")).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole("button", { name: /^withdraw$/i })).not.toBeInTheDocument());
    expect(screen.queryByText("raw backend text")).not.toBeInTheDocument();
  });
});

// ================================================================ CREATE

async function openCreate() {
  renderSection();
  await screen.findAllByTestId("java-offer");
  await userEvent.click(screen.getByRole("button", { name: /create offer/i }));
  await screen.findByLabelText(/application/i);
}

async function fillAndSubmit({ salary = "2400000.50", expires } = {}) {
  await userEvent.type(screen.getByLabelText(/salary/i), salary);
  if (expires !== undefined) fireEvent.change(screen.getByLabelText(/offer expires/i), { target: { value: expires } });
  await userEvent.click(screen.getByRole("button", { name: /^save offer$/i }));
}

const createCalls = () => calls((u, m) => u === "/api/v1/offers" && m === "POST");

describe("JavaOffersSection — create", () => {
  it("offers only applications at the offer stage, preselecting the job's employment type", async () => {
    await openCreate();

    const picker = screen.getByLabelText(/application/i);
    expect(within(picker).getByRole("option", { name: /Backend Engineer — Selected/ })).toBeInTheDocument();
    expect(within(picker).queryByRole("option", { name: /QA Analyst/ })).not.toBeInTheDocument();
    expect(picker).toHaveValue("app-sel");
    expect(screen.getByLabelText(/employment type/i)).toHaveValue("FULL_TIME");
    expect(screen.getByLabelText(/currency/i)).toHaveValue("INR");
    expect(screen.getByText(/1 other application is not at that stage/)).toBeInTheDocument();
  });

  it("pre-selects the specific application when applicationId is provided even with multiple eligible applications", async () => {
    routes.push((url) => {
      if (url === "/api/v1/applications/by-candidate/7") {
        return ok([
          { id: "app-1", candidateId: 7, jobId: "job-1", status: "NEGOTIATION", duplicate: false },
          { id: "app-2", candidateId: 7, jobId: "job-2", status: "NEGOTIATION", duplicate: false },
        ]);
      }
      return undefined;
    });

    render(
      <ToastProvider>
        <JavaOffersSection candidateId={7} applicationId="app-2" />
      </ToastProvider>
    );
    await screen.findAllByTestId("java-offer");
    await userEvent.click(screen.getByRole("button", { name: /create offer/i }));
    const picker = await screen.findByLabelText(/application/i);
    expect(picker).toHaveValue("app-2");
    expect(screen.getByLabelText(/employment type/i)).toHaveValue("CONTRACT");
  });

  it("sends exactly the Java create contract, marked for the Offer Service", async () => {
    routes.push((url, init) => {
      if (url === "/api/v1/offers" && init.method === "POST") {
        offers = [offer(NEW_ID, "PENDING", { jobTitle: "Backend Engineer" }), ...offers];
        return ok(offers[0], 201);
      }
      return undefined;
    });
    await openCreate();
    fireEvent.change(screen.getByLabelText(/currency/i), { target: { value: "USD" } });
    fireEvent.change(screen.getByLabelText(/employment type/i), { target: { value: "FREELANCER" } });

    await fillAndSubmit({ expires: "2099-12-31T17:45" });

    expect(await screen.findByText("Offer created")).toBeInTheDocument();
    const [[, init]] = createCalls();
    expect(init.headers["X-Offer-Api"]).toBe("java");
    expect(init.credentials).toBe("same-origin");
    const body = JSON.parse(init.body);
    expect(body).toEqual({
      applicationId: "app-sel",
      salary: 2400000.5,
      currency: "USD",
      employmentType: "FREELANCER",
      expiresAt: "2099-12-31T17:45:00+05:30",
    });
    for (const forbidden of ["candidateId", "jobId", "tenantId", "creatorUserId", "status", "amount", "candidate_id", "notes", "rate_card"]) {
      expect(body).not.toHaveProperty(forbidden);
    }
  });

  it("after creating, closes the form and refetches the Java list to show the new offer", async () => {
    routes.push((url, init) => {
      if (url === "/api/v1/offers" && init.method === "POST") {
        offers = [offer(NEW_ID, "PENDING", { jobTitle: "Brand New Role" }), ...offers];
        return ok(offers[0], 201);
      }
      return undefined;
    });
    await openCreate();
    await fillAndSubmit();

    expect(await screen.findByText(/Brand New Role/)).toBeInTheDocument();
    expect(screen.queryByLabelText(/^application/i)).not.toBeInTheDocument();
    expect(calls((u) => u === LIST_URL)).toHaveLength(2);
    expect(calls((u) => u.includes("candidate_id"))).toHaveLength(0);
    const newRow = (await screen.findAllByTestId("java-offer")).find((r) => within(r).queryByText(/Brand New Role/));
    expect(within(newRow).getByRole("button", { name: /details/i })).toBeInTheDocument();
    expect(within(newRow).getByRole("button", { name: /^withdraw$/i })).toBeInTheDocument();
    expect(within(newRow).queryByRole("button", { name: /generate review link/i })).not.toBeInTheDocument();
  });

  it.each([
    ["0", /greater than zero/],
    ["-5", /at most 13 digits/],
    ["12.345", /at most 13 digits and 2 decimals/],
    ["abc", /at most 13 digits/],
  ])("rejects salary %s locally without calling the backend", async (salary, text) => {
    await openCreate();
    await fillAndSubmit({ salary });

    expect(screen.getByText(text)).toBeInTheDocument();
    expect(createCalls()).toHaveLength(0);
  });

  it("rejects a past expiry locally without calling the backend", async () => {
    await openCreate();
    await fillAndSubmit({ expires: "2020-01-01T10:00" });

    expect(screen.getByText("Must be in the future")).toBeInTheDocument();
    expect(createCalls()).toHaveLength(0);
  });

  it.each([
    [400, "VALIDATION_FAILED", ["salary must be greater than zero"], "salary must be greater than zero"],
    [409, "DUPLICATE_OFFER", [], "This application already has a pending offer. Withdraw it before creating another."],
    [409, "APPLICATION_NOT_ELIGIBLE", [], "This application is not at the offer stage (Selected or Negotiation)."],
    [400, "EMPLOYMENT_TYPE_MISMATCH", [], "The employment type must match the job's employment type. Choose the job's type, or Freelancer."],
    [403, "PERMISSION_DENIED", [], "You don't have permission to do this."],
    [404, "NOT_FOUND", [], "The application or offer could not be found."],
    [503, "SERVICE_UNAVAILABLE", [], "The Offer Service is unavailable right now. Please try again shortly."],
  ])("a %s %s from create is shown as a friendly message", async (status, code, details, text) => {
    routes.push((url, init) => (url === "/api/v1/offers" && init.method === "POST" ? fail(status, code, details) : undefined));
    await openCreate();
    await fillAndSubmit();

    expect(await screen.findByRole("alert")).toHaveTextContent(text);
    expect(screen.queryByText("raw backend text")).not.toBeInTheDocument();
    expect(screen.getByLabelText(/^application/i)).toBeInTheDocument(); // form stays open
  });

  it("a network failure on create is shown as service unavailable", async () => {
    routes.push((url, init) => {
      if (url === "/api/v1/offers" && init.method === "POST") throw new TypeError("Failed to fetch");
      return undefined;
    });
    await openCreate();
    await fillAndSubmit();

    expect(await screen.findByRole("alert")).toHaveTextContent(/unavailable right now/);
  });

  it("a 401 on create goes through the normal session handling (refresh, then sign-out)", async () => {
    const unauthorized = vi.fn();
    setUnauthorizedHandler(unauthorized);
    routes.push((url, init) => {
      if (url === "/api/v1/offers" && init.method === "POST") return fail(401, "AUTH_ERROR");
      if (url === "/api/v1/auth/refresh") return fail(401, "AUTH_ERROR");
      return undefined;
    });
    await openCreate();
    await fillAndSubmit();

    expect(await screen.findByRole("alert")).toHaveTextContent(/session has expired/);
    expect(calls((u) => u === "/api/v1/auth/refresh")).toHaveLength(1);
    expect(unauthorized).toHaveBeenCalled();
  });
});

// ================================================== TWO HIRING FLOWS (job type)

describe("JavaOffersSection — the job's employment type picks the flow", () => {
  const freelancerJob = (url) =>
    url === "/api/v1/jobs/job-1" ? bare({ id: "job-1", title: "Data Annotator", employmentType: "FREELANCER" }) : undefined;

  it("a freelancer job shows Create Rate Card and hides Create Offer", async () => {
    routes.push(freelancerJob);
    renderSection({ applicationId: "app-sel", candidate: { id: 7, name: "Priya S" } });

    expect(await screen.findByRole("button", { name: /create rate card/i })).toBeInTheDocument();
    expect(screen.getByText(/Data Annotator is a freelancer position/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /create offer/i })).not.toBeInTheDocument();
  });

  it("Create Rate Card opens the rate-card panel for this candidate", async () => {
    routes.push(freelancerJob);
    const user = userEvent.setup();
    renderSection({ applicationId: "app-sel", candidate: { id: 7, name: "Priya S" } });

    await user.click(await screen.findByRole("button", { name: /create rate card/i }));
    await waitFor(() => expect(calls((u) => u.startsWith("/api/v1/rate-cards"))).not.toHaveLength(0));
  });

  it("any other job keeps Create Offer and shows no rate-card action", async () => {
    renderSection({ applicationId: "app-sel" });

    expect(await screen.findAllByTestId("java-offer")).toHaveLength(2);
    await waitFor(() => expect(calls((u) => u === "/api/v1/jobs/job-1")).toHaveLength(1));
    expect(screen.getByRole("button", { name: /create offer/i })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /create rate card/i })).not.toBeInTheDocument();
  });
});
