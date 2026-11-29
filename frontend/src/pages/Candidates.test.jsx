import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
const toast = vi.fn();
const openModal = vi.fn();

vi.mock("../lib/api.js", () => ({
  api: { get: (...a) => get(...a), post: (...a) => post(...a) },
  unwrap: (r) => (r && typeof r === "object" && "data" in r ? r.data : r),
  toUserOptions: (r) => {
    const body = (r && typeof r === "object" && "data" in r ? r.data : r) || {};
    const options = Array.isArray(body.options) ? body.options : [];
    return { options, matched_department: true };
  },
}));
let currentAuth = { role: "MANAGEMENT", user: { name: "Mgr" }, has: () => true, isManagement: true };

vi.mock("../state/AuthContext.jsx", () => ({
  useAuth: () => currentAuth,
}));
vi.mock("../state/ModalContext.jsx", () => ({ useModal: () => ({ openModal }) }));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => toast }));
vi.mock("react-router-dom", () => ({ useNavigate: () => vi.fn() }));

import Candidates from "./Candidates.jsx";

const JOB_A = "aaaaaaaa-0000-0000-0000-000000000001";
const JOB_B = "bbbbbbbb-0000-0000-0000-000000000002";

const APPS = [
  { id: "app-1", candidateId: 101, jobId: JOB_A, status: "L1_SELECTED", createdAt: "2026-09-02T00:00:00Z" },
  { id: "app-2", candidateId: 101, jobId: JOB_B, status: "SCREENING", createdAt: "2026-09-01T00:00:00Z" },
  { id: "app-3", candidateId: 102, jobId: JOB_A, status: "SCREENING", createdAt: "2026-09-01T00:00:00Z" },
];

function page(items) {
  return { data: { items, total: items.length, page: 1, size: 25, pages: items.length ? 1 : 0 } };
}

function routeGets({ byStatus = APPS } = {}) {
  get.mockImplementation(async (url) => {
    if (url.startsWith("/applications/by-status/")) {
      const s = decodeURIComponent(url.split("/").pop());
      return { data: byStatus.filter((a) => a.status === s) };
    }
    if (url.startsWith("/candidates/search?")) {
      return page([
        { id: 101, name: "Asha", email: "asha@x.io" },
        { id: 102, name: "Ravi", email: "ravi@x.io" },
      ]);
    }
    if (url.startsWith("/applications/by-candidates?ids=")) {
      const ids = url.split("=")[1].split(",").map(Number);
      return { data: APPS.filter((a) => ids.includes(a.candidateId)) };
    }
    if (url.startsWith("/jobs/")) {
      const jobId = url.split("/jobs/")[1];
      if (jobId === JOB_A) return { data: { id: JOB_A, title: "Backend Engineer", client: "Acme Corp", department: "Engineering", hiringManagerUserId: 5 } };
      if (jobId === JOB_B) return { data: { id: JOB_B, title: "Frontend Engineer", client: "Globex", department: "Product", hiringManagerUserId: 6 } };
      return { data: { id: jobId, title: "Software Engineer", client: "Acme Corp", department: "Engineering" } };
    }
    if (url.startsWith("/users/hiring-manager-options")) {
      return { data: { options: [{ id: 5, name: "Meera Iyer" }, { id: 6, name: "John Doe" }] } };
    }
    throw new Error("unexpected GET " + url);
  });
}

const urls = () => get.mock.calls.map((c) => c[0]);
// Status labels also appear as <option>s in the filter dropdowns.
const inTable = (text) => screen.queryAllByText(text).filter((el) => el.tagName !== "OPTION");

beforeEach(() => {
  currentAuth = { role: "MANAGEMENT", user: { name: "Mgr" }, has: () => true, isManagement: true };
  get.mockReset();
  post.mockReset();
  toast.mockReset();
  openModal.mockReset();
});

describe("Candidates page composition", () => {
  it("loads candidate applications as separate table rows (one application = one row)", async () => {
    routeGets();
    render(<Candidates />);

    // Asha has 2 applications, Ravi has 1 application -> total 3 rows
    const ashaLinks = await screen.findAllByText("Asha");
    expect(ashaLinks.length).toBe(2);
    expect(screen.getAllByText("Ravi").length).toBe(1);

    await waitFor(() => expect(inTable("SCREENING").length).toBe(2));
    expect(inTable("L1-SELECTED").length).toBe(1);

    expect(urls()).toContain("/candidates/search?size=25&page=1");
    expect(urls()).toContain("/applications/by-candidates?ids=101,102");

    // JOB_A is held by Asha (row 1) and Ravi (row 3); JOB_B by Asha (row 2).
    expect(screen.getAllByText("#aaaaaaaa").length).toBe(2);
    expect(screen.getAllByText("#bbbbbbbb").length).toBe(1);

    // Application IDs and column header rendered
    expect(screen.getByText("Application Id")).toBeDefined();
    const app1Link = screen.getByText("#app-1");
    expect(app1Link).toBeDefined();
    expect(screen.getByText("#app-2")).toBeDefined();
    expect(screen.getByText("#app-3")).toBeDefined();

    // Clicking Application ID opens modal
    fireEvent.click(app1Link);
    expect(openModal).toHaveBeenCalled();

    // Role and Client resolved from jobs
    expect(await screen.findAllByText("Backend Engineer")).toHaveLength(2);
    expect(screen.getAllByText("Frontend Engineer")).toHaveLength(1);
    expect(screen.getAllByText("Acme Corp")).toHaveLength(2);
    expect(screen.getAllByText("Globex")).toHaveLength(1);
  });

  it("renders a multi-job candidate (Akash with Job A & Job B) across two separate rows with distinct statuses", async () => {
    const JOB_1 = "9fb8e276-0000-0000-0000-000000000001";
    const JOB_2 = "485da383-0000-0000-0000-000000000002";
    const akashApps = [
      { id: "app-101", candidateId: 4, jobId: JOB_1, status: "SCREENING", createdAt: "2026-09-02T00:00:00Z" },
      { id: "app-102", candidateId: 4, jobId: JOB_2, status: "JD_SHARED", createdAt: "2026-09-01T00:00:00Z" },
    ];
    get.mockImplementation(async (url) => {
      if (url.startsWith("/candidates/search?")) {
        return page([{ id: 4, name: "akash", email: "akash@gmail.com", mobile: "1111111111" }]);
      }
      if (url.startsWith("/applications/by-candidates?ids=")) {
        return { data: akashApps };
      }
      throw new Error("unexpected GET " + url);
    });

    render(<Candidates />);

    const akashRows = await screen.findAllByText("akash");
    expect(akashRows.length).toBe(2);

    // Verify distinct job IDs in separate rows
    expect(screen.getByText("#9fb8e276")).toBeDefined();
    expect(screen.getByText("#485da383")).toBeDefined();

    // Verify distinct statuses in separate rows
    expect(inTable("SCREENING").length).toBe(1);
    expect(inTable("JD SHARED").length).toBe(1);

    // Email and mobile are displayed for each application row
    expect(screen.getAllByText("akash@gmail.com").length).toBe(2);
    expect(screen.getAllByText("1111111111").length).toBe(2);
  });

  it("renders a candidate with 3 jobs across three separate rows", async () => {
    const JOB_1 = "11111111-0000-0000-0000-000000000001";
    const JOB_2 = "22222222-0000-0000-0000-000000000002";
    const JOB_3 = "33333333-0000-0000-0000-000000000003";
    const threeApps = [
      { id: "app-1", candidateId: 4, jobId: JOB_1, status: "SCREENING", createdAt: "2026-09-03T00:00:00Z" },
      { id: "app-2", candidateId: 4, jobId: JOB_2, status: "JD_SHARED", createdAt: "2026-09-02T00:00:00Z" },
      { id: "app-3", candidateId: 4, jobId: JOB_3, status: "L1_SCHEDULED", createdAt: "2026-09-01T00:00:00Z" },
    ];
    get.mockImplementation(async (url) => {
      if (url.startsWith("/candidates/search?")) {
        return page([{ id: 4, name: "akash", email: "akash@gmail.com" }]);
      }
      if (url.startsWith("/applications/by-candidates?ids=")) {
        return { data: threeApps };
      }
      throw new Error("unexpected GET " + url);
    });

    render(<Candidates />);

    const rows = await screen.findAllByText("akash");
    expect(rows.length).toBe(3);
    expect(screen.getByText("#11111111")).toBeDefined();
    expect(screen.getByText("#22222222")).toBeDefined();
    expect(screen.getByText("#33333333")).toBeDefined();
  });

  it("renders a candidate with 0 applications in one row with 'No application'", async () => {
    get.mockImplementation(async (url) => {
      if (url.startsWith("/candidates/search?")) {
        return page([{ id: 5, name: "Baba", email: "baba@gmail.com" }]);
      }
      if (url.startsWith("/applications/by-candidates?ids=")) {
        return { data: [] };
      }
      throw new Error("unexpected GET " + url);
    });

    render(<Candidates />);

    expect(await screen.findByText("Baba")).toBeDefined();
    expect(screen.getByText("No application")).toBeDefined();
    expect(screen.getAllByText("—").length).toBeGreaterThan(0);
  });

  it("resolves the status filter in Application Service and never sends status to Candidate Service", async () => {
    routeGets();
    render(<Candidates />);
    await screen.findAllByText("Asha");
    get.mockClear();

    fireEvent.change(screen.getByDisplayValue("All statuses"), { target: { value: "SCREENING" } });

    await waitFor(() => expect(urls()).toContain("/applications/by-candidates?ids=101,102"));
    const search = urls().find((u) => u.startsWith("/candidates/search?"));
    expect(urls()[0]).toBe("/applications/by-status/SCREENING");
    expect(search).toContain("ids=101,102");
    expect(search).not.toContain("status");
  });

  it("does not query Candidate Service when no application has the filtered status", async () => {
    routeGets({ byStatus: [] });
    render(<Candidates />);
    await screen.findAllByText("Asha");
    get.mockClear();

    fireEvent.change(screen.getByDisplayValue("All statuses"), { target: { value: "HOLD" } });

    await screen.findByText("No candidates match these filters");
    expect(urls()).toEqual(["/applications/by-status/HOLD"]);
  });

  it("moves the selected application through Application Service bulk-status", async () => {
    routeGets();
    post.mockResolvedValue({ message: "1 application(s) updated", data: { affected: 1, skipped: [] } });
    render(<Candidates />);
    await screen.findByText("Ravi");

    // Checkboxes: [header, Asha app-1, Asha app-2, Ravi app-3]
    fireEvent.click(screen.getAllByRole("checkbox")[3]);
    fireEvent.change(await screen.findByDisplayValue("Change status…"), {
      target: { value: "SCREENING_SELECTED" },
    });

    await waitFor(() =>
      expect(post).toHaveBeenCalledWith("/applications/bulk-status", {
        applicationIds: ["app-3"],
        status: "SCREENING_SELECTED",
      })
    );
    expect(post).not.toHaveBeenCalledWith("/candidates/bulk", expect.anything());
  });

  // Opens "Assign recruiter" for the Ravi row and picks a recruiter in BulkAssignModal.
  async function bulkAssignRavi(recruiter) {
    routeGets();
    render(<Candidates />);
    await screen.findByText("Ravi");
    fireEvent.click(screen.getAllByRole("checkbox")[3]);
    fireEvent.click(await screen.findByRole("button", { name: /assign recruiter/i }));
    const renderBulkAssign = openModal.mock.calls.at(-1)[0];
    renderBulkAssign(vi.fn()).props.onAssign(recruiter);
    await waitFor(() =>
      expect(post).toHaveBeenCalledWith("/candidates/bulk", { action: "assign", ids: [102], value: recruiter })
    );
  }

  const toastTexts = () => toast.mock.calls.map((c) => String(c[0]));

  it("bulk assign shows Candidate Service's count message", async () => {
    post.mockResolvedValue({ status: "success", message: "1 candidate(s) updated", data: { affected: 1, skipped: [] } });
    await bulkAssignRavi("Meera Iyer");

    await waitFor(() => expect(toast).toHaveBeenCalledWith("1 candidate(s) updated"));
  });

  it("bulk assign never toasts null or undefined, even without a message", async () => {
    post.mockResolvedValue({ status: "success", message: null, data: { affected: 2, skipped: [] } });
    await bulkAssignRavi("Meera Iyer");

    await waitFor(() => expect(toast).toHaveBeenCalledWith("2 updated"));
    expect(toastTexts().some((t) => /null|undefined/.test(t))).toBe(false);
  });

  it("bulk assign with skipped rows keeps the count in the error toast", async () => {
    post.mockResolvedValue({
      status: "success", message: "0 candidate(s) updated",
      data: { affected: 0, skipped: [{ id: 102, reason: "Candidate not found" }] },
    });
    await bulkAssignRavi("Meera Iyer");

    await waitFor(() =>
      expect(toast).toHaveBeenCalledWith("0 candidate(s) updated. 1 skipped: Candidate not found", "err")
    );
    expect(toastTexts().some((t) => /null|undefined/.test(t))).toBe(false);
  });

  it("renders 'Update Status / Move Pipeline' action button and opens status modal on click", async () => {
    routeGets();
    render(<Candidates />);
    await screen.findAllByText("Asha");

    const moveButtons = screen.getAllByTitle("Update Status / Move Pipeline");
    expect(moveButtons.length).toBeGreaterThan(0);
    expect(moveButtons[0]).not.toBeDisabled();

    fireEvent.click(moveButtons[0]);
    expect(openModal).toHaveBeenCalledTimes(1);
  });

  it("scopes candidates for RECRUITER to include candidates from assigned jobs", async () => {
    currentAuth = {
      role: "RECRUITER",
      user: { id: 24, name: "recruiter1", username: "recruiter1" },
      has: () => true,
      isManagement: false,
    };

    get.mockImplementation(async (url) => {
      if (url === "/applications/by-recruiter-user/24") {
        return { data: [] };
      }
      if (url.startsWith("/applications/by-recruiter/")) {
        return { data: [] };
      }
      if (url.startsWith("/candidates/search?recruiter=")) {
        return { data: { items: [] } };
      }
      if (url.startsWith("/jobs?recruiterUserId=24")) {
        return { data: { items: [{ id: JOB_A, title: "Backend Engineer", client: "Acme Corp" }] } };
      }
      if (url === `/applications/by-job/${JOB_A}`) {
        return { data: [{ id: "app-3", candidateId: 102, jobId: JOB_A, status: "SCREENING" }] };
      }
      if (url.startsWith("/candidates/search?")) {
        return page([{ id: 102, name: "Ravi", email: "ravi@x.io" }]);
      }
      if (url.startsWith("/applications/by-candidates?ids=")) {
        return { data: [{ id: "app-3", candidateId: 102, jobId: JOB_A, status: "SCREENING" }] };
      }
      if (url.startsWith("/jobs/")) {
        return { data: { id: JOB_A, title: "Backend Engineer", client: "Acme Corp" } };
      }
      if (url.startsWith("/users/hiring-manager-options")) {
        return { data: { options: [] } };
      }
      throw new Error("unexpected GET " + url);
    });

    render(<Candidates />);

    // Ravi from JOB_A assigned to recruiter 24 should be visible
    expect(await screen.findByText("Ravi")).toBeDefined();
    expect(urls()).toContain("/jobs?recruiterUserId=24&size=100");
    expect(urls()).toContain(`/applications/by-job/${JOB_A}`);
    const searchCall = urls().find((u) => u.startsWith("/candidates/search?") && u.includes("ids="));
    expect(searchCall).toContain("ids=102");
  });

  it("scopes candidates for HIRING_MANAGER to include candidates from assigned jobs", async () => {
    currentAuth = {
      role: "HIRING_MANAGER",
      user: { id: 5, name: "ManagerIT", username: "itmanager" },
      has: () => true,
      isManagement: false,
    };

    get.mockImplementation(async (url) => {
      if (url.startsWith("/jobs?hiringManagerUserId=5")) {
        return { data: { items: [{ id: JOB_A, title: "Backend Engineer", client: "Acme Corp" }] } };
      }
      if (url === `/applications/by-job/${JOB_A}`) {
        return { data: [{ id: "app-3", candidateId: 102, jobId: JOB_A, status: "SCREENING" }] };
      }
      if (url.startsWith("/candidates/search?")) {
        return page([{ id: 102, name: "Ravi", email: "ravi@x.io" }]);
      }
      if (url.startsWith("/applications/by-candidates?ids=")) {
        return { data: [{ id: "app-3", candidateId: 102, jobId: JOB_A, status: "SCREENING" }] };
      }
      if (url.startsWith("/jobs/")) {
        return { data: { id: JOB_A, title: "Backend Engineer", client: "Acme Corp" } };
      }
      if (url.startsWith("/users/hiring-manager-options")) {
        return { data: { options: [] } };
      }
      throw new Error("unexpected GET " + url);
    });

    render(<Candidates />);

    expect(await screen.findByText("Ravi")).toBeDefined();
    expect(urls()).toContain("/jobs?hiringManagerUserId=5&size=100");
    expect(urls()).toContain(`/applications/by-job/${JOB_A}`);
    const searchCall = urls().find((u) => u.startsWith("/candidates/search?") && u.includes("ids="));
    expect(searchCall).toContain("ids=102");
  });
});

