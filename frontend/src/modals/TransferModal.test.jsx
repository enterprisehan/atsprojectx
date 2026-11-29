import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import TransferModal from "./TransferModal.jsx";
import { api } from "../lib/api.js";
import { ToastProvider } from "../state/ToastContext.jsx";

// Auth Service picker body (bare) and Candidate Service bodies (ApiResponse envelope).
const RECRUITER_OPTIONS = {
  options: [
    { id: 21, name: "Asha Rao", username: "asha", email: "asha@x.test", active: true, department: null },
    { id: 22, name: "Ravi Kumar", username: "ravi", email: "ravi@x.test", active: true, department: null },
  ],
  matchedDepartment: true,
};
const wrap = (data) => ({ status: "success", message: null, data });

function renderModal(onClose = vi.fn()) {
  render(
    <ToastProvider>
      <TransferModal onClose={onClose} />
    </ToastProvider>
  );
  return onClose;
}

let post;
beforeEach(() => {
  vi.restoreAllMocks();
  vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === "/users/recruiter-options") return Promise.resolve(RECRUITER_OPTIONS);
    if (path === "/candidates/by-recruiter/Asha%20Rao") {
      return Promise.resolve(wrap([
        { id: 7, name: "Priya S", position: "Annotator", status: null },
        { id: 8, name: "Kiran M", position: "QA", status: null },
      ]));
    }
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  // CandidateTransferRequest -> ApiResponse<{ affected, from, to }>, with the legacy message.
  post = vi.spyOn(api, "post").mockResolvedValue({
    status: "success",
    message: "Transferred 1 candidate(s) from Asha Rao to Ravi Kumar",
    data: { affected: 1, from: "Asha Rao", to: "Ravi Kumar" },
  });
});

async function pickRecruiters(user) {
  await screen.findAllByRole("option", { name: "Asha Rao (@asha)" });
  const [fromSelect, toSelect] = screen.getAllByRole("combobox");
  await user.selectOptions(fromSelect, "Asha Rao");
  await screen.findByText("Priya S");
  await user.selectOptions(toSelect, "Ravi Kumar");
}

describe("TransferModal — Java CandidateTransferRequest", () => {
  it("sends fromRecruiter/toRecruiter/ids for the selected candidates", async () => {
    const user = userEvent.setup();
    const onClose = renderModal();
    await pickRecruiters(user);

    await user.click(screen.getByRole("checkbox", { name: /Priya S/ }));
    await user.click(screen.getByRole("button", { name: "Transfer" }));

    await waitFor(() => expect(post).toHaveBeenCalled());
    const [path, payload] = post.mock.calls[0];
    expect(path).toBe("/candidates/transfer");
    expect(payload).toEqual({ fromRecruiter: "Asha Rao", toRecruiter: "Ravi Kumar", ids: [7] });
    expect(payload).not.toHaveProperty("from_recruiter");
    expect(payload).not.toHaveProperty("to_recruiter");
    expect(await screen.findByText("Transferred 1 candidate(s) from Asha Rao to Ravi Kumar")).toBeInTheDocument();
    expect(onClose).toHaveBeenCalled();
  });

  it("'Move all' sends ids: null so Candidate Service moves every candidate", async () => {
    const user = userEvent.setup();
    renderModal();
    await pickRecruiters(user);

    await user.click(screen.getByRole("checkbox", { name: /Move all/ }));
    await user.click(screen.getByRole("button", { name: "Transfer" }));

    await waitFor(() => expect(post).toHaveBeenCalled());
    expect(post.mock.calls[0][1]).toEqual({ fromRecruiter: "Asha Rao", toRecruiter: "Ravi Kumar", ids: null });
  });

  it("shows the Candidate Service error and stays open", async () => {
    const user = userEvent.setup();
    post.mockRejectedValue(new Error("No candidates found for recruiter: Asha Rao"));
    const onClose = renderModal();
    await pickRecruiters(user);

    await user.click(screen.getByRole("checkbox", { name: /Move all/ }));
    await user.click(screen.getByRole("button", { name: "Transfer" }));

    expect(await screen.findByText("No candidates found for recruiter: Asha Rao")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });
});
