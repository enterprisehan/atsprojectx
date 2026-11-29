import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const navigate = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a) },
}));
vi.mock("react-router-dom", () => ({ useNavigate: () => navigate }));

import Reports from "./Reports.jsx";

// Job Service's GET /analytics/requirements-report body: the ApiResponse
// envelope around snake_case rows, ids as UUIDs, owners already named.
const JOB_A = "8d0e7a8e-0000-4000-8000-00000000000a";
const JOB_B = "8d0e7a8e-0000-4000-8000-00000000000b";
const REPORT = {
  status: "success",
  message: null,
  data: [
    {
      id: JOB_A, role: "Process Associate", client: "Han Digital", department: "Annotation",
      hiring_manager: "Meera Iyer", recruiter: "Asha Rao, Ravi Kumar", posted_by: "Vikram S",
      job_status: "ACTIVE", no_of_positions: 3, date_created: "2026-09-30",
      candidates: 8, in_pipeline: 2, progressed: 3, rejected: 3, hired: 2,
    },
    {
      id: JOB_B, role: "QA Lead", client: "Acme", department: null,
      hiring_manager: "", recruiter: "", posted_by: "User #7",
      job_status: "HOLD", no_of_positions: 1, date_created: "2026-09-01",
      candidates: 0, in_pipeline: 0, progressed: 0, rejected: 0, hired: 0,
    },
  ],
};

beforeEach(() => {
  get.mockReset();
  navigate.mockReset();
});

afterEach(() => vi.restoreAllMocks());

describe("Reports — requirements report", () => {
  it("calls the Java report endpoint and renders one row per requirement", async () => {
    get.mockResolvedValue(REPORT);
    render(<Reports />);

    expect(await screen.findByText("Process Associate")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/analytics/requirements-report");

    const rowA = screen.getByText("Process Associate").closest("tr");
    for (const text of ["Han Digital", "Active", "Vikram S", "Annotation", "Meera Iyer", "Asha Rao, Ravi Kumar"]) {
      expect(within(rowA).getByText(text)).toBeInTheDocument();
    }
    const rowB = screen.getByText("QA Lead").closest("tr");
    expect(within(rowB).getByText("On hold")).toBeInTheDocument();
    expect(within(rowB).getByText("User #7")).toBeInTheDocument();
    // blank owners fall back to the em dash, as before
    expect(within(rowB).getAllByText("—").length).toBeGreaterThanOrEqual(3);
  });

  it("shows the headline totals summed across rows", async () => {
    get.mockResolvedValue(REPORT);
    render(<Reports />);

    expect(await screen.findByText(/2 requirement\(s\) · 8 applied · 2 hired · 3 rejected\./)).toBeInTheDocument();
  });

  it("formats date_created as DD-MM-YYYY", async () => {
    get.mockResolvedValue(REPORT);
    render(<Reports />);

    const rowA = (await screen.findByText("Process Associate")).closest("tr");
    expect(within(rowA).getByText("30-09-2026")).toBeInTheDocument();
  });

  it("links each requirement to its per-job report", async () => {
    const user = userEvent.setup();
    get.mockResolvedValue(REPORT);
    render(<Reports />);

    await user.click(await screen.findByText("Process Associate"));
    expect(navigate).toHaveBeenCalledWith(`/requirements/${JOB_A}/report`);
  });

  it("shows the empty state for a tenant without requirements", async () => {
    get.mockResolvedValue({ status: "success", message: null, data: [] });
    render(<Reports />);

    expect(await screen.findByText("No requirements posted yet.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Export CSV/ })).toBeDisabled();
  });

  it("exports the same rows and columns to CSV", async () => {
    const user = userEvent.setup();
    let blob = null;
    URL.createObjectURL = vi.fn((b) => { blob = b; return "blob:report"; });
    URL.revokeObjectURL = vi.fn();
    const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
    get.mockResolvedValue(REPORT);
    render(<Reports />);

    await user.click(await screen.findByRole("button", { name: /Export CSV/ }));

    expect(click).toHaveBeenCalled();
    // jsdom's Blob has no .text(); FileReader is implemented.
    const csv = await new Promise((resolve) => {
      const reader = new FileReader();
      reader.onload = () => resolve(reader.result);
      reader.readAsText(blob);
    });
    const lines = csv.split("\r\n");
    expect(lines[0]).toBe(
      '"Requirement","Client","Status","Posted By","Department","Hiring Manager","Recruiter","Applied","In Pipeline","Rejected","Hired","Posted"',
    );
    expect(lines[1]).toBe(
      '"Process Associate","Han Digital","ACTIVE","Vikram S","Annotation","Meera Iyer","Asha Rao, Ravi Kumar","8","2","3","2","2026-09-30"',
    );
    expect(lines[2]).toBe('"QA Lead","Acme","HOLD","User #7","","","","0","0","0","0","2026-09-01"');
  });

  it("surfaces a failed report instead of an empty table", async () => {
    get.mockRejectedValue(Object.assign(new Error("Data from a dependent service could not be obtained."), { status: 502 }));
    render(<Reports />);

    expect(await screen.findByText(/dependent service could not be obtained/)).toBeInTheDocument();
    expect(screen.queryByText("No requirements posted yet.")).not.toBeInTheDocument();
  });
});
