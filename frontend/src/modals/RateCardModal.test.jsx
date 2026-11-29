import React from "react";
import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import RateCardModal from "./RateCardModal.jsx";
import { ToastProvider } from "../state/ToastContext.jsx";

// Real rateCardApi / offerApi / api.js against a stubbed fetch: the tests see
// exactly what would go over the wire to the Offer Service.

const OFFER_ID = "6c2f1d0e-0000-4000-8000-0000000000aa";
const OFFER_B_ID = "6c2f1d0e-0000-4000-8000-0000000000bb";
const CARD_ID = "6c2f1d0e-0000-4000-8000-0000000000cc";
const RULES_URL = "/api/v1/rate-cards/card-rules";
const CARDS_URL = "/api/v1/rate-cards?candidateId=7&page=1&size=100";
const OFFERS_URL = "/api/v1/offers?candidateId=7&page=1&size=100";

const RULES = {
  employmentTypes: ["FULL_TIME", "FREELANCER"],
  autoInvoiceable: ["HOURLY"],
  capRequiredFor: ["DAILY", "HOURLY", "MONTHLY", "WEEKLY"],
  byEmploymentType: {
    FULL_TIME: { category: "payroll", billingTypes: ["MONTHLY", "FIXED"] },
    FREELANCER: { category: "freelance", billingTypes: ["HOURLY", "DAILY", "WEEKLY", "FIXED"] },
  },
};

const ok = (data, status = 200) => ({ ok: true, status, json: async () => ({ status: "success", message: null, data }) });
const notFound = () => ({ ok: false, status: 404, json: async () => ({ status: 404, error: "NOT_FOUND", message: "x" }) });

function offer(status, employmentType = "FREELANCER", overrides = {}) {
  return {
    id: OFFER_ID, applicationId: "app-1", candidateId: 7, jobId: "job-1", candidateName: "Priya S",
    jobTitle: "Data Annotator", employmentType, salary: 900000, currency: "INR", status,
    ...overrides,
  };
}

// A first hire (offer A, accepted in March) and a re-hire (offer B, accepted in October).
const offerA = () => offer("ACCEPTED", "FREELANCER", { acceptedAt: "2026-03-02T10:00:00+05:30" });
const offerB = () => offer("ACCEPTED", "FREELANCER", {
  id: OFFER_B_ID, applicationId: "app-2", jobId: "job-2", jobTitle: "QA Lead",
  acceptedAt: "2026-10-20T10:00:00+05:30",
});

function card(status, overrides = {}) {
  return {
    id: CARD_ID, offerId: OFFER_ID, candidateId: 7, employmentType: "FREELANCER", category: "freelance",
    billingType: "HOURLY", currency: "INR", rate: 1250, maxHours: 160, status, version: 1,
    binding: status === "ACCEPTED", createdByName: "hr.user", createdAt: "2026-10-29T10:00:00+05:30",
    role: "Senior Annotator", project: null, startDate: null, endDate: null, notes: null,
    sentAt: null, acceptedAt: null, revisionNotes: null, withdrawnReason: null,
    ...overrides,
  };
}

let offers;
let cards;
let applications; // null = application-service unavailable (404)
let jobs;
let fetchMock;

beforeEach(() => {
  vi.restoreAllMocks();
  offers = [offer("ACCEPTED")];
  cards = [];
  applications = null;
  jobs = {};
  fetchMock = vi.fn(async (url, init = {}) => {
    const u = String(url);
    const method = init.method || "GET";
    if (u === RULES_URL) return ok(RULES);
    if (u === OFFERS_URL) return ok({ items: offers, total: offers.length, page: 1, size: 100, pages: 1 });
    if (u === CARDS_URL) return ok({ items: cards, total: cards.length, page: 1, size: 100, pages: 1 });
    if (u === "/api/v1/applications/by-candidate/7" && applications) return ok(applications);
    if (u.startsWith("/api/v1/jobs/") && jobs[u.slice("/api/v1/jobs/".length)]) {
      return { ok: true, status: 200, json: async () => jobs[u.slice("/api/v1/jobs/".length)] };
    }
    if (u === "/api/v1/rate-cards" && method === "POST") return ok(card("DRAFT"), 201);
    if (u === `/api/v1/rate-cards/${CARD_ID}/accept-on-behalf` && method === "POST") return ok(card("ACCEPTED"));
    return notFound();
  });
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  vi.unstubAllGlobals();
});

const renderModal = (applicationId) =>
  render(
    <ToastProvider>
      <RateCardModal candidate={{ id: 7, name: "Priya S", position: "Annotator", status: "OFFER_ACCEPTED" }}
        applicationId={applicationId} onClose={() => {}} />
    </ToastProvider>
  );

/** A freelancer job's application at the offer stage, and a full-time one. */
function freelancerAndPayrollApplications() {
  applications = [
    { id: "app-fl", candidateId: 7, jobId: "job-fl", status: "SELECTED", duplicate: false },
    { id: "app-ft", candidateId: 7, jobId: "job-ft", status: "SELECTED", duplicate: false },
  ];
  jobs = {
    "job-fl": { id: "job-fl", title: "Data Annotator", employmentType: "FREELANCER" },
    "job-ft": { id: "job-ft", title: "Backend Engineer", employmentType: "FULL_TIME" },
  };
}

const calls = (pathPrefix, method) =>
  fetchMock.mock.calls.filter(([u, init = {}]) => String(u).startsWith(pathPrefix) && (init.method || "GET") === method);

/** Fills a freelance HOURLY card, submits it, and returns the POST body. */
async function createHourlyCard(user) {
  await user.click(screen.getByRole("button", { name: "HOURLY" }));
  await user.type(screen.getByPlaceholderText("e.g. 1200"), "1250");
  await user.type(screen.getByPlaceholderText("e.g. 160"), "160");
  await user.click(screen.getByRole("button", { name: /create draft/i }));
  await waitFor(() => expect(calls("/api/v1/rate-cards", "POST")).toHaveLength(1));
  return JSON.parse(calls("/api/v1/rate-cards", "POST")[0][1].body);
}

describe("RateCardModal (Offer Service rate cards)", () => {
  it("raises a freelance card under the accepted offer, with the Java payload", async () => {
    const user = userEvent.setup();
    renderModal();

    await user.click(await screen.findByRole("button", { name: /new rate card/i }));
    expect(screen.getByText(/Freelancer \(freelance\)/)).toBeInTheDocument();
    for (const basis of ["HOURLY", "DAILY", "WEEKLY", "FIXED"]) {
      expect(screen.getByRole("button", { name: basis })).toBeInTheDocument();
    }
    expect(screen.queryByRole("button", { name: "MONTHLY" })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "HOURLY" }));
    await user.type(screen.getByPlaceholderText("e.g. 1200"), "1250");
    await user.type(screen.getByPlaceholderText("e.g. 160"), "160");
    await user.click(screen.getByRole("button", { name: /create draft/i }));

    await waitFor(() => expect(calls("/api/v1/rate-cards", "POST")).toHaveLength(1));
    const body = JSON.parse(calls("/api/v1/rate-cards", "POST")[0][1].body);
    expect(body).toMatchObject({
      offerId: OFFER_ID, candidateId: 7, billingType: "HOURLY", rate: "1250", maxHours: 160, currency: "INR",
      role: "Annotator",
    });
    expect(body).not.toHaveProperty("employmentType");
    expect(body).not.toHaveProperty("candidate_id");
  });

  it("does not offer an hours cap on a payroll card", async () => {
    offers = [offer("ACCEPTED", "FULL_TIME")];
    const user = userEvent.setup();
    renderModal();

    await user.click(await screen.findByRole("button", { name: /new rate card/i }));
    expect(screen.getByRole("button", { name: "MONTHLY" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "HOURLY" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "MONTHLY" }));
    expect(screen.getByText("Not applicable to payroll")).toBeInTheDocument();
    expect(screen.queryByPlaceholderText("e.g. 160")).not.toBeInTheDocument();
  });

  it("explains that an accepted offer is needed, and offers no new card without one", async () => {
    offers = [offer("PENDING")];
    renderModal();

    expect(await screen.findByText(/other jobs take an offer instead/i)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /new rate card/i })).not.toBeInTheDocument();
  });

  it("lists cards from data.items and records acceptance on behalf", async () => {
    cards = [card("SENT")];
    vi.spyOn(window, "confirm").mockReturnValue(true);
    const user = userEvent.setup();
    renderModal();

    expect(await screen.findByText("INR 1,250")).toBeInTheDocument();
    expect(screen.getByText("160 h")).toBeInTheDocument();
    // A card under negotiation: no second one for this candidate.
    expect(screen.queryByRole("button", { name: /new rate card/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: /record acceptance/i }));
    await waitFor(() => expect(calls(`/api/v1/rate-cards/${CARD_ID}/accept-on-behalf`, "POST")).toHaveLength(1));
  });

  // --- one live card per offer, one negotiation per candidate (V9) ---------

  it("re-hire: an accepted card under offer A does not stop a new card under the newer offer B", async () => {
    // A listed first on purpose: the newest acceptance is chosen, not the first row.
    offers = [offerA(), offerB()];
    cards = [card("ACCEPTED", { offerId: OFFER_ID })];
    const user = userEvent.setup();
    renderModal();

    await user.click(await screen.findByRole("button", { name: /new rate card/i }));
    expect(screen.getByText(/Under the accepted offer for QA Lead/)).toBeInTheDocument();

    const body = await createHourlyCard(user);
    expect(body.offerId).toBe(OFFER_B_ID);
    expect(body.candidateId).toBe(7);
  });

  it.each(["DRAFT", "SENT", "REVISION_REQUESTED"])(
    "a %s card blocks another negotiation, even under a different accepted offer",
    async (status) => {
      offers = [offerB(), offerA()];
      cards = [card(status, { offerId: OFFER_ID })];
      renderModal();

      expect(await screen.findByText("INR 1,250")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: /new rate card/i })).not.toBeInTheDocument();
    }
  );

  it("skips an accepted offer that already has a live card, even when it is the newest", async () => {
    const newerA = offer("ACCEPTED", "FREELANCER", { acceptedAt: "2026-10-25T10:00:00+05:30" });
    const olderB = offer("ACCEPTED", "FREELANCER", {
      id: OFFER_B_ID, jobTitle: "QA Lead", acceptedAt: "2026-03-02T10:00:00+05:30",
    });
    offers = [newerA, olderB];
    cards = [card("ACCEPTED", { offerId: OFFER_ID })];
    const user = userEvent.setup();
    renderModal();

    await user.click(await screen.findByRole("button", { name: /new rate card/i }));
    expect(screen.getByText(/Under the accepted offer for QA Lead/)).toBeInTheDocument();
    expect((await createHourlyCard(user)).offerId).toBe(OFFER_B_ID);
  });

  it("offers no new card when every accepted offer already has a live card", async () => {
    offers = [offerA()];
    cards = [card("ACCEPTED", { offerId: OFFER_ID })];
    renderModal();

    expect(await screen.findByText("INR 1,250")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /new rate card/i })).not.toBeInTheDocument();
  });

  it("a withdrawn card frees its offer for a new card", async () => {
    offers = [offerA()];
    cards = [card("WITHDRAWN", { offerId: OFFER_ID, withdrawnReason: "Wrong rate" })];
    const user = userEvent.setup();
    renderModal();

    await user.click(await screen.findByRole("button", { name: /new rate card/i }));
    expect((await createHourlyCard(user)).offerId).toBe(OFFER_ID);
  });

  it("will not send a draft without a start date, and says what is missing", async () => {
    cards = [card("DRAFT", { startDate: null })];
    renderModal();

    const send = await screen.findByRole("button", { name: /mark as sent/i });
    expect(send).toBeDisabled();
    expect(screen.getByText("Add a start date (Edit terms) before sending.")).toBeInTheDocument();
  });

  it("sends a complete draft", async () => {
    cards = [card("DRAFT", { startDate: "2026-11-01" })];
    const user = userEvent.setup();
    renderModal();

    const send = await screen.findByRole("button", { name: /mark as sent/i });
    expect(send).toBeEnabled();
    await user.click(send);
    await waitFor(() => expect(calls(`/api/v1/rate-cards/${CARD_ID}/send`, "POST")).toHaveLength(1));
  });

  describe("freelancer hiring flow (card raised on the application, no offer)", () => {
    it("raises the card on the freelancer application, with applicationId and no offerId", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      const user = userEvent.setup();
      renderModal("app-fl");

      await user.click(await screen.findByRole("button", { name: /new rate card/i }));
      expect(screen.getByText(/Freelancer hiring for Data Annotator/)).toBeInTheDocument();
      expect(screen.getByText(/Freelancer \(freelance\)/)).toBeInTheDocument();
      const body = await createHourlyCard(user);
      expect(body).toMatchObject({ applicationId: "app-fl", candidateId: 7, billingType: "HOURLY", role: "Annotator" });
      expect(body).not.toHaveProperty("offerId");
    });

    it("prefers the freelancer application over a legacy accepted offer", async () => {
      freelancerAndPayrollApplications();
      const user = userEvent.setup();
      renderModal();

      await user.click(await screen.findByRole("button", { name: /new rate card/i }));
      const body = await createHourlyCard(user);
      expect(body.applicationId).toBe("app-fl");
      expect(body).not.toHaveProperty("offerId");
    });

    it("a full-time application is never a rate-card target", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      jobs["job-fl"] = { id: "job-fl", title: "Data Annotator", employmentType: "CONTRACT" };
      renderModal("app-ft");

      expect(await screen.findByText(/other jobs take an offer instead/i)).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: /new rate card/i })).not.toBeInTheDocument();
    });

    it("offers no second card while the application already has a live one", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      cards = [card("WITHDRAWN", { offerId: null, applicationId: "app-fl" }),
        card("ACCEPTED", { id: "other-card", offerId: null, applicationId: "app-fl" })];
      renderModal("app-fl");

      expect((await screen.findAllByText("INR 1,250")).length).toBe(2);
      expect(screen.queryByRole("button", { name: /new rate card/i })).not.toBeInTheDocument();
    });

    it("pre-fills the billing basis mapped to the job's pricing model, and staff can override it", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      jobs["job-fl"] = { ...jobs["job-fl"], currency: "INR", engagement: {
        pricingModel: { code: "DAY_RATE", label: "Day rate", active: true, attributes: { rateCardBillingType: "DAILY" } },
        budgetUnit: { code: "DAY", label: "per day" },
      } };
      const user = userEvent.setup();
      renderModal("app-fl");

      await user.click(await screen.findByRole("button", { name: /new rate card/i }));
      await waitFor(() => expect(screen.getByRole("button", { name: "DAILY" })).toHaveClass("on"));
      expect(screen.getByText(/Pre-filled from the job's pricing model \(Day rate\)/)).toBeInTheDocument();

      await user.click(screen.getByRole("button", { name: "HOURLY" }));
      expect(screen.getByRole("button", { name: "HOURLY" })).toHaveClass("on");
      expect(screen.getByRole("button", { name: "DAILY" })).not.toHaveClass("on");
    });

    it("ignores a configured billing basis that freelancer cards do not allow", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      jobs["job-fl"] = { ...jobs["job-fl"], engagement: {
        pricingModel: { code: "MONTHLY_FEE", label: "Monthly fee", active: true, attributes: { rateCardBillingType: "MONTHLY" } },
      } };
      const user = userEvent.setup();
      renderModal("app-fl");

      await user.click(await screen.findByRole("button", { name: /new rate card/i }));
      await waitFor(() => expect(fetchMock.mock.calls.some(([u]) => String(u) === "/api/v1/jobs/job-fl")).toBe(true));
      for (const basis of ["HOURLY", "DAILY", "WEEKLY", "FIXED"]) {
        expect(screen.getByRole("button", { name: basis })).not.toHaveClass("on");
      }
      expect(screen.queryByText(/Pre-filled/)).not.toBeInTheDocument();
    });

    it("requires a role before the draft can be created", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      const user = userEvent.setup();
      renderModal("app-fl");

      await user.click(await screen.findByRole("button", { name: /new rate card/i }));
      await user.clear(screen.getByPlaceholderText("e.g. Senior Annotator, Batch QA"));
      await user.click(screen.getByRole("button", { name: "HOURLY" }));
      await user.type(screen.getByPlaceholderText("e.g. 1200"), "1250");
      await user.type(screen.getByPlaceholderText("e.g. 160"), "160");
      await user.click(screen.getByRole("button", { name: /create draft/i }));

      expect(await screen.findByText("Required")).toBeInTheDocument();
      expect(calls("/api/v1/rate-cards", "POST")).toHaveLength(0);
    });

    it("displays requirement budget and allows setting rate via Use Min and Use Max buttons", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      jobs["job-fl"] = {
        ...jobs["job-fl"],
        minSalary: 200,
        maxSalary: 500,
        currency: "INR",
        budgetUnit: "HOUR",
      };
      const user = userEvent.setup();
      renderModal("app-fl");

      await user.click(await screen.findByRole("button", { name: /new rate card/i }));
      expect(await screen.findByText(/Requirement Budget/i)).toBeInTheDocument();
      expect(screen.getByText(/200 – 500/)).toBeInTheDocument();

      const useMinBtn = screen.getByRole("button", { name: /use min \(200\)/i });
      await user.click(useMinBtn);
      expect(screen.getByPlaceholderText("e.g. 1200")).toHaveValue("200");

      const useMaxBtn = screen.getByRole("button", { name: /use max \(500\)/i });
      await user.click(useMaxBtn);
      expect(screen.getByPlaceholderText("e.g. 1200")).toHaveValue("500");
    });

    it("warns when rate exceeds requirement budget and requires checking exception box", async () => {
      offers = [];
      freelancerAndPayrollApplications();
      jobs["job-fl"] = {
        ...jobs["job-fl"],
        minSalary: 200,
        maxSalary: 500,
        currency: "INR",
        budgetUnit: "HOUR",
      };
      const user = userEvent.setup();
      renderModal("app-fl");

      await user.click(await screen.findByRole("button", { name: /new rate card/i }));
      await user.click(screen.getByRole("button", { name: "HOURLY" }));
      const rateInput = screen.getByPlaceholderText("e.g. 1200");
      await user.type(rateInput, "600"); // Exceeds 500 max budget
      await user.type(screen.getByPlaceholderText("e.g. 160"), "160");

      // Warning and checkbox appear
      expect(await screen.findByText(/rate exceeds requirement budget \(max: inr 500\)/i)).toBeInTheDocument();
      const exceptionCheckbox = screen.getByRole("checkbox", { name: /allow exceeding requirement budget/i });
      expect(exceptionCheckbox).not.toBeChecked();

      // Attempting to submit without checking the exception fails
      await user.click(screen.getByRole("button", { name: /create draft/i }));
      expect(await screen.findByText(/Exceeds requirement budget of INR 500/i)).toBeInTheDocument();
      expect(calls("/api/v1/rate-cards", "POST")).toHaveLength(0);

      // Checking the exception allows submission and appends exception justification
      await user.click(exceptionCheckbox);
      const reasonInput = screen.getByPlaceholderText(/reason for rate exception/i);
      await user.type(reasonInput, "Client approved niche expert");

      await user.click(screen.getByRole("button", { name: /create draft/i }));
      await waitFor(() => expect(calls("/api/v1/rate-cards", "POST")).toHaveLength(1));
      const body = JSON.parse(calls("/api/v1/rate-cards", "POST")[0][1].body);
      expect(body.rate).toBe("600");
      expect(body.notes).toContain("[Budget Exception: Rate INR 600 exceeds requirement max budget 500. Reason: Client approved niche expert]");
    });
  });
});
