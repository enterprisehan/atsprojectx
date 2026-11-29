import { render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), patch: vi.fn() },
}));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => vi.fn() }));

import StatusModal from "./StatusModal.jsx";

// Bare Job Service JobResponse (GET /jobs/{id}).
const JOB = {
  id: "job-1", title: "Process Associate", department: "Annotation", status: "ACTIVE",
  hiringManagerUserId: 5, recruiters: [{ recruiterUserId: 21 }],
};
// Bare Auth Service picker body.
const HM_OPTIONS = {
  options: [
    { id: 5, name: "Meera Iyer", username: "meera", email: "meera@x.test", active: true, department: "Annotation" },
    { id: 6, name: "Karthik N", username: "karthik", email: "karthik@x.test", active: true, department: "Annotation" },
  ],
  matchedDepartment: true,
};
// Application Service wraps its bodies in the ApiResponse envelope.
const wrap = (data) => ({ status: "success", message: "ok", data });
const ACTIONS = [{ action: "application.shortlist", target: "SHORTLISTED", permission: "application.manage", reasonRequired: false }];

function routes(job) {
  return (path) => {
    if (path === "/jobs/job-1") return Promise.resolve(job);
    if (path.startsWith("/users/hiring-manager-options")) return Promise.resolve(HM_OPTIONS);
    if (path === "/applications/by-candidate/c-1/job/job-1") return Promise.resolve(wrap({ id: "app-1" }));
    if (path === "/applications/app-1/actions") return Promise.resolve(wrap(ACTIONS));
    return Promise.reject(new Error(`unexpected GET ${path}`));
  };
}

const CANDIDATE = { id: "c-1", name: "Priya S", status: "SCREENING", jobId: "job-1" };

beforeEach(() => { get.mockReset(); });

describe("StatusModal — bare Java bodies", () => {
  it("renders the job header from the bare GET /jobs/{id} body and names the assigned HM", async () => {
    get.mockImplementation(routes(JOB));
    render(<StatusModal candidate={CANDIDATE} onClose={vi.fn()} />);

    expect(await screen.findByText("Process Associate · Annotation")).toBeInTheDocument();
    expect(await screen.findByText("Meera Iyer")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/users/hiring-manager-options?department=Annotation");
  });

  it("lists eligible hiring managers from the bare picker body when none is assigned", async () => {
    get.mockImplementation(routes({ ...JOB, hiringManagerUserId: null }));
    render(<StatusModal candidate={CANDIDATE} onClose={vi.fn()} />);

    expect(await screen.findByText(
      "Unassigned — eligible Annotation hiring managers: Meera Iyer, Karthik N",
    )).toBeInTheDocument();
  });

  it("falls back to the user id when the assigned HM is not among the options", async () => {
    get.mockImplementation(routes({ ...JOB, hiringManagerUserId: 99 }));
    render(<StatusModal candidate={CANDIDATE} onClose={vi.fn()} />);

    expect(await screen.findByText("User #99")).toBeInTheDocument();
  });

  it("still resolves the application and its actions from wrapped Application Service bodies", async () => {
    get.mockImplementation(routes(JOB));
    render(<StatusModal candidate={CANDIDATE} onClose={vi.fn()} />);

    expect(await screen.findByText("Shortlist")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/applications/by-candidate/c-1/job/job-1");
    expect(get).toHaveBeenCalledWith("/applications/app-1/actions");
  });
});
