import { render, screen, waitFor, fireEvent, within } from "@testing-library/react";
import { beforeEach, afterEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
const toast = vi.fn();
const openModal = vi.fn();

vi.mock("../../lib/api.js", () => ({
  api: { get: (...a) => get(...a), post: (...a) => post(...a) },
  unwrap: (r) => (r && typeof r === "object" && "data" in r ? r.data : r),
  toUserOptions: (r) => {
    const body = (r && typeof r === "object" && "data" in r ? r.data : r) || {};
    const options = Array.isArray(body.options) ? body.options : [];
    return { options, matched_department: true };
  },
}));
vi.mock("../../state/AuthContext.jsx", () => ({
  useAuth: () => ({
    role: "MANAGEMENT",
    user: { name: "Mgr" },
    has: () => true,
    isManagement: true,
  }),
}));
vi.mock("../../state/ModalContext.jsx", () => ({ useModal: () => ({ openModal }) }));
vi.mock("../../state/ToastContext.jsx", () => ({ useToast: () => toast }));
vi.mock("react-router-dom", () => ({ useNavigate: () => vi.fn() }));

import Candidates from "../Candidates.jsx";

const APPS = [
  { id: "app-1", candidateId: 101, jobId: "job-1", status: "SCREENING", createdAt: "2026-09-02T00:00:00Z" },
  { id: "app-2", candidateId: 102, jobId: "job-2", status: "L1_SCHEDULED", createdAt: "2026-09-01T00:00:00Z" },
];

function routeGets() {
  get.mockImplementation(async (url) => {
    if (url.startsWith("/candidates/search?")) {
      return {
        data: {
          items: [
            { id: 101, name: "Asha", email: "asha@x.io", experience: "4" },
            { id: 102, name: "Ravi", email: "ravi@x.io", experience: "2" },
          ],
          total: 2,
          page: 1,
          size: 25,
          pages: 2,
        },
      };
    }
    if (url.startsWith("/applications/by-candidates?ids=")) {
      return { data: APPS };
    }
    if (url.startsWith("/jobs/")) {
      return { data: { id: "job-1", title: "Backend Engineer", client: "Acme Corp" } };
    }
    if (url.startsWith("/users/hiring-manager-options")) {
      return { data: { options: [] } };
    }
    throw new Error("unexpected GET " + url);
  });
}

describe("Candidates mobile view", () => {
  beforeEach(() => {
    get.mockReset();
    post.mockReset();
    toast.mockReset();
    openModal.mockReset();
    window.__MOCK_IS_MOBILE__ = true;
  });

  afterEach(() => {
    delete window.__MOCK_IS_MOBILE__;
  });

  it("renders mobile cards instead of desktop table when on mobile viewport", async () => {
    routeGets();
    render(<Candidates />);

    // Verify CandidateCards are rendered
    const ashaCard = await screen.findByTestId("candidate-card-app-1");
    expect(ashaCard).toBeInTheDocument();
    const raviCard = screen.getByTestId("candidate-card-app-2");
    expect(raviCard).toBeInTheDocument();

    // Verify desktop table tag is not present
    expect(screen.queryByRole("table")).not.toBeInTheDocument();

    // Card contains details
    expect(within(ashaCard).getByText("Asha")).toBeInTheDocument();
    expect(within(raviCard).getByText("Ravi")).toBeInTheDocument();
    expect(within(ashaCard).getByText("SCREENING")).toBeInTheDocument();
    expect(within(raviCard).getByText("L1 SCHEDULED")).toBeInTheDocument();
  });

  it("handles mobile candidate selection and opens detail modal", async () => {
    routeGets();
    render(<Candidates />);

    await screen.findByTestId("candidate-card-app-1");

    const checkbox = screen.getByRole("checkbox", { name: "Select candidate Asha" });
    expect(checkbox).not.toBeChecked();

    fireEvent.click(checkbox);
    expect(checkbox).toBeChecked();

    // Details button opens modal
    const detailButtons = screen.getAllByRole("button", { name: "Details →" });
    fireEvent.click(detailButtons[0]);
    expect(openModal).toHaveBeenCalled();
  });

  it("renders mobile pagination and allows page navigation", async () => {
    routeGets();
    render(<Candidates />);

    const nextBtn = await screen.findByRole("button", { name: "Next page" });
    expect(nextBtn).toBeEnabled();

    expect(screen.getByText("Total records:")).toBeInTheDocument();

    fireEvent.click(nextBtn);
    await waitFor(() => {
      expect(get).toHaveBeenCalledWith(expect.stringContaining("page=2"));
    });
  });
});
