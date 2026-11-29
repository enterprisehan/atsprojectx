import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
const toast = vi.fn();
const openModal = vi.fn();

vi.mock("../lib/api.js", () => ({
  api: {
    get: (...a) => get(...a),
    post: (...a) => post(...a),
  },
  unwrap: (r) => (r && typeof r === "object" && "data" in r ? r.data : r),
}));

vi.mock("../state/AuthContext.jsx", () => ({
  useAuth: () => ({
    role: "RECRUITER",
    user: { id: 24, name: "recruiter1", username: "recruiter1" },
    has: () => true,
    isManagement: false,
  }),
}));

vi.mock("../state/ModalContext.jsx", () => ({
  useModal: () => ({ openModal }),
}));

vi.mock("../state/ToastContext.jsx", () => ({
  useToast: () => toast,
}));

vi.mock("react-router-dom", () => ({
  useNavigate: () => vi.fn(),
}));

import RateCards from "./RateCards.jsx";

const SAMPLE_RATE_CARDS = [
  {
    id: "rc-1",
    candidateId: 101,
    candidateName: "Aasthanaz Makandar",
    candidateEmail: "aasthanaz@example.com",
    role: "testing",
    billingType: "HOURLY",
    rate: "200",
    currency: "INR",
    startDate: "2026-11-16",
    endDate: "2026-11-30",
    status: "ACCEPTED",
  },
  {
    id: "rc-2",
    candidateId: 102,
    candidateName: "Divya Shree M",
    candidateEmail: "divyashreem@example.com",
    role: "Freelance Developer",
    billingType: "HOURLY",
    rate: "200",
    currency: "INR",
    startDate: null,
    endDate: null,
    status: "DRAFT",
  },
];

const SAMPLE_CANDIDATES = [
  {
    id: 101,
    name: "Aasthanaz Makandar",
    email: "aasthanaz@example.com",
    position: "testing",
    client: "Acme",
  },
  {
    id: 102,
    name: "Divya Shree M",
    email: "divyashreem@example.com",
    position: "Freelance Developer",
    client: "Globex",
  },
  {
    id: 103,
    name: "Priya Sharma",
    email: "priya@example.com",
    position: "Backend Architect",
    client: "TechCorp",
  },
];

function routeGets() {
  get.mockImplementation(async (url) => {
    if (url.startsWith("/rate-cards")) {
      return {
        data: {
          items: SAMPLE_RATE_CARDS,
          total: SAMPLE_RATE_CARDS.length,
          page: 1,
          size: 100,
          pages: 1,
        },
      };
    }
    if (url.startsWith("/candidates/search?ids=")) {
      return {
        data: {
          items: SAMPLE_CANDIDATES.filter((c) => url.includes(String(c.id))),
        },
      };
    }
    if (url.startsWith("/candidates/search")) {
      return {
        data: {
          items: SAMPLE_CANDIDATES,
          total: SAMPLE_CANDIDATES.length,
          page: 1,
          size: 50,
          pages: 1,
        },
      };
    }
    if (url.startsWith("/candidates/")) {
      const cid = Number(url.split("/candidates/")[1]);
      const found = SAMPLE_CANDIDATES.find((c) => c.id === cid);
      return { data: found || { id: cid, name: `Candidate #${cid}` } };
    }
    throw new Error("unexpected GET " + url);
  });
}

beforeEach(() => {
  get.mockReset();
  post.mockReset();
  toast.mockReset();
  openModal.mockReset();
});

describe("RateCards page", () => {
  it("renders rate cards table with loaded records", async () => {
    routeGets();
    render(<RateCards />);

    expect(await screen.findByText("Rate Cards — Freelancer")).toBeInTheDocument();
    expect(await screen.findByText("Aasthanaz Makandar")).toBeInTheDocument();
    expect(screen.getByText("Divya Shree M")).toBeInTheDocument();
    expect(screen.getByText("ACCEPTED")).toBeInTheDocument();
    expect(screen.getByText("DRAFT")).toBeInTheDocument();
  });

  it("clicking '+ Create Rate Card' button opens the candidate picker modal", async () => {
    routeGets();
    render(<RateCards />);

    const createBtn = await screen.findByRole("button", { name: /create rate card/i });
    expect(createBtn).toBeInTheDocument();

    fireEvent.click(createBtn);

    expect(await screen.findByText("Select Candidate for Rate Card")).toBeInTheDocument();
    expect(screen.getByPlaceholderText(/search candidates by name/i)).toBeInTheDocument();

    // Verify candidates are rendered in picker
    expect(await screen.findByText("Priya Sharma")).toBeInTheDocument();
    expect(screen.getByText("Backend Architect")).toBeInTheDocument();
  });

  it("filters candidate list when typing in search input", async () => {
    routeGets();
    render(<RateCards />);

    fireEvent.click(await screen.findByRole("button", { name: /create rate card/i }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Select Candidate for Rate Card")).toBeInTheDocument();

    const searchInput = within(dialog).getByPlaceholderText(/search candidates by name/i);
    fireEvent.change(searchInput, { target: { value: "Priya" } });

    expect(within(dialog).getByText("Priya Sharma")).toBeInTheDocument();
    expect(within(dialog).queryByText("Aasthanaz Makandar")).not.toBeInTheDocument();
  });

  it("selecting a candidate closes picker and opens RateCardModal", async () => {
    routeGets();
    render(<RateCards />);

    fireEvent.click(await screen.findByRole("button", { name: /create rate card/i }));
    await screen.findByText("Select Candidate for Rate Card");

    // Click on Priya Sharma
    const priyaCard = await screen.findByText("Priya Sharma");
    fireEvent.click(priyaCard);

    // Modal should close and openModal should be called with RateCardModal
    await waitFor(() => {
      expect(screen.queryByText("Select Candidate for Rate Card")).not.toBeInTheDocument();
    });
    expect(openModal).toHaveBeenCalledTimes(1);
  });

  it("closing candidate picker modal with Cancel or Close button closes it", async () => {
    routeGets();
    render(<RateCards />);

    fireEvent.click(await screen.findByRole("button", { name: /create rate card/i }));
    expect(await screen.findByText("Select Candidate for Rate Card")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: /cancel/i }));

    await waitFor(() => {
      expect(screen.queryByText("Select Candidate for Rate Card")).not.toBeInTheDocument();
    });
  });
});
