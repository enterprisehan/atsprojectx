import { render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

// Auth Service stores and issues the canonical uppercase built-in role names
// (SYSTEM_ADMIN, MANAGEMENT, HR_MANAGER, RECRUITER, HIRING_MANAGER,
// INTERVIEW_PANELIST). The frontend's role checks must compare against those.

const get = vi.fn();
let authValue;

vi.mock("../lib/api.js", () => ({
  api: { get: (...a) => get(...a), post: vi.fn(), patch: vi.fn() },
  toUserOptions: (r) => (r && r.data ? r.data : r) || { options: [] },
  unwrap: (r) => (r && r.data ? r.data : r),
}));
vi.mock("./AuthContext.jsx", () => ({ useAuth: () => authValue }));
vi.mock("./ModalContext.jsx", () => ({ useModal: () => ({ openModal: vi.fn() }) }));
vi.mock("./ToastContext.jsx", () => ({ useToast: () => vi.fn() }));
vi.mock("react-router-dom", () => ({ useNavigate: () => vi.fn() }));

import Requirements from "../pages/Requirements.jsx";
import EditDepartmentModal from "../modals/EditDepartmentModal.jsx";

const EMPTY_PAGE = { status: "success", message: null, data: { items: [], total: 0, page: 1, size: 10, pages: 0 } };

function auth(role, id = 21) {
  return { role, user: { id, name: "Asha" }, has: () => false, isManagement: false };
}

beforeEach(() => {
  get.mockReset();
  get.mockResolvedValue(EMPTY_PAGE);
});

describe("canonical uppercase role names", () => {
  it("Requirements scopes a RECRUITER to their own assignments", async () => {
    authValue = auth("RECRUITER", 21);
    render(<Requirements />);
    await waitFor(() => expect(get.mock.calls.some((c) => c[0]?.startsWith("/jobs"))).toBe(true));
    const jobCall = get.mock.calls.find((c) => c[0]?.startsWith("/jobs"));
    expect(jobCall?.[0]).toContain("recruiterUserId=21");
  });

  it("Requirements scopes a HIRING_MANAGER to their own assignments", async () => {
    authValue = auth("HIRING_MANAGER", 33);
    render(<Requirements />);
    await waitFor(() => expect(get.mock.calls.some((c) => c[0]?.startsWith("/jobs"))).toBe(true));
    const jobCall = get.mock.calls.find((c) => c[0]?.startsWith("/jobs"));
    expect(jobCall?.[0]).toContain("hiringManagerUserId=33");
  });

  it("Requirements does not scope a legacy lowercase 'recruiter' value", async () => {
    authValue = auth("recruiter", 21);
    render(<Requirements />);
    await waitFor(() => expect(get.mock.calls.some((c) => c[0]?.startsWith("/jobs"))).toBe(true));
    const jobCall = get.mock.calls.find((c) => c[0]?.startsWith("/jobs"));
    expect(jobCall?.[0]).not.toContain("recruiterUserId");
  });

  it("Requirements does not scope MANAGEMENT", async () => {
    authValue = auth("MANAGEMENT", 1);
    render(<Requirements />);
    await waitFor(() => expect(get.mock.calls.some((c) => c[0]?.startsWith("/jobs"))).toBe(true));
    const jobCall = get.mock.calls.find((c) => c[0]?.startsWith("/jobs"));
    expect(jobCall?.[0]).not.toContain("recruiterUserId");
  });

  it("EditDepartmentModal explains the department for a HIRING_MANAGER (StaffResponse.userType)", () => {
    render(<EditDepartmentModal user={{ id: 5, name: "Meera", userType: "HIRING_MANAGER", department: null }} onClose={vi.fn()} />);
    expect(screen.getByText(/Assign hiring manager/)).toBeInTheDocument();
  });

  it("EditDepartmentModal shows no hiring-manager hint for a RECRUITER", () => {
    render(<EditDepartmentModal user={{ id: 6, name: "Ravi", userType: "RECRUITER", department: null }} onClose={vi.fn()} />);
    expect(screen.queryByText(/Assign hiring manager/)).not.toBeInTheDocument();
  });
});
