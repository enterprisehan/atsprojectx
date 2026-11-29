import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import ChangePasswordModal from "./ChangePasswordModal.jsx";
import { api } from "../lib/api.js";
import { ToastProvider } from "../state/ToastContext.jsx";

function renderModal(onClose = vi.fn()) {
  render(
    <ToastProvider>
      <ChangePasswordModal onClose={onClose} />
    </ToastProvider>
  );
  return onClose;
}

const input = (name) => document.querySelector(`[name="${name}"]`);

async function fillAndSubmit(user, { oldPassword = "oldpass1", newPassword = "newpass1", confirmPassword = "newpass1" } = {}) {
  await user.type(input("oldPassword"), oldPassword);
  await user.type(input("newPassword"), newPassword);
  await user.type(input("confirmPassword"), confirmPassword);
  await user.click(screen.getByRole("button", { name: "Update password" }));
}

let post;
beforeEach(() => {
  vi.restoreAllMocks();
  // Auth Service answers with a bare MessageResponse { message }.
  post = vi.spyOn(api, "post").mockResolvedValue({ message: "Password changed successfully." });
});

describe("ChangePasswordModal — Java Auth Service contract", () => {
  it("posts exactly the ChangePasswordRequest fields in camelCase", async () => {
    const user = userEvent.setup();
    renderModal();

    await fillAndSubmit(user);

    await waitFor(() => expect(post).toHaveBeenCalled());
    const [path, payload] = post.mock.calls[0];
    expect(path).toBe("/auth/change_password");
    expect(payload).toEqual({ oldPassword: "oldpass1", newPassword: "newpass1", confirmPassword: "newpass1" });
    for (const legacy of ["old_password", "new_password", "confirm_password", "user_id", "username"]) {
      expect(payload).not.toHaveProperty(legacy);
    }
  });

  it("shows the Java success message and closes", async () => {
    const user = userEvent.setup();
    const onClose = renderModal();

    await fillAndSubmit(user);

    expect(await screen.findByText("Password changed successfully.")).toBeInTheDocument();
    expect(onClose).toHaveBeenCalled();
  });

  it("shows the Java error message and stays open", async () => {
    const user = userEvent.setup();
    post.mockRejectedValue(new Error("Old password is incorrect"));
    const onClose = renderModal();

    await fillAndSubmit(user);

    expect(await screen.findByText("Old password is incorrect")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Update password" })).toBeEnabled();
  });

  it("still blocks mismatched new passwords before calling the API", async () => {
    const user = userEvent.setup();
    renderModal();

    await fillAndSubmit(user, { confirmPassword: "different1" });

    expect(await screen.findByText("New passwords do not match")).toBeInTheDocument();
    expect(post).not.toHaveBeenCalled();
  });
});
