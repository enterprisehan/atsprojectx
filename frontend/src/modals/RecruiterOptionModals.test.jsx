import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), post: vi.fn() },
}));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => vi.fn() }));

import BulkAssignModal from "./BulkAssignModal.jsx";
import TransferModal from "./TransferModal.jsx";

// Auth Service's actual body: bare, not an array, not in an envelope.
const RECRUITER_OPTIONS = {
  options: [
    { id: 21, name: "Asha Rao", username: "asha", email: "asha@x.test", active: true, department: "Annotation" },
    { id: 22, name: "Ravi Kumar", username: "ravi", email: "ravi@x.test", active: true, department: null },
  ],
  matchedDepartment: true,
};

beforeEach(() => {
  get.mockReset();
  get.mockImplementation((path) => {
    if (path === "/users/recruiter-options") return Promise.resolve(RECRUITER_OPTIONS);
    // Candidate Service wraps its body in the ApiResponse envelope.
    if (path.startsWith("/candidates/by-recruiter/")) {
      return Promise.resolve({ status: "success", message: "ok", data: [{ id: 7, name: "Priya S", position: "Annotator", status: "SCREENING" }] });
    }
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
});

describe("BulkAssignModal", () => {
  // Submit reads `form.rec`, a named form property jsdom does not implement,
  // so this covers the option list only — the part the response shape affects.
  it("lists recruiters from the bare recruiter-options body", async () => {
    const user = userEvent.setup();
    render(<BulkAssignModal count={3} onClose={vi.fn()} onAssign={vi.fn()} />);

    expect(await screen.findByRole("option", { name: "Asha Rao" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Ravi Kumar" })).toBeInTheDocument();

    await user.selectOptions(screen.getByRole("combobox"), "Ravi Kumar");
    expect(screen.getByRole("combobox")).toHaveValue("Ravi Kumar");
  });
});

describe("TransferModal", () => {
  it("fills both recruiter selects from the bare recruiter-options body", async () => {
    render(<TransferModal onClose={vi.fn()} />);
    expect(await screen.findAllByRole("option", { name: "Asha Rao (@asha)" })).toHaveLength(2);
    expect(screen.getAllByRole("option", { name: "Ravi Kumar (@ravi)" })).toHaveLength(2);
  });

  it("still loads the source recruiter's candidates from the wrapped Candidate Service body", async () => {
    const user = userEvent.setup();
    render(<TransferModal onClose={vi.fn()} />);
    await screen.findAllByRole("option", { name: "Asha Rao (@asha)" });

    const [fromSelect] = screen.getAllByRole("combobox");
    await user.selectOptions(fromSelect, "Asha Rao");

    expect(await screen.findByText("Priya S")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/candidates/by-recruiter/Asha%20Rao");
  });
});
