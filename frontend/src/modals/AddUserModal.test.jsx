import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import AddUserModal from "./AddUserModal.jsx";
import { api } from "../lib/api.js";
import { ToastProvider } from "../state/ToastContext.jsx";

// Auth Service GET /roles: a bare RoleResponse[].
const ROLES = [
  { name: "MANAGEMENT", label: "Management", description: "", modules: [], admin: true, builtin: true, active: true, permissions: [] },
  { name: "RECRUITER", label: "Recruiter", description: "", modules: [], admin: false, builtin: true, active: true, permissions: [] },
  { name: "candidate", label: "Candidate", description: "", modules: [], admin: false, builtin: true, active: true, permissions: [] },
];

function renderModal(onClose = vi.fn()) {
  render(
    <ToastProvider>
      <AddUserModal onClose={onClose} />
    </ToastProvider>
  );
  return onClose;
}

const input = (name) => document.querySelector(`[name="${name}"]`);

async function fillAndSubmit(user, { role = "RECRUITER", department = "Annotation" } = {}) {
  await user.type(input("name"), "Asha Rao");
  await user.type(input("username"), "asha");
  await user.type(input("email"), "asha@example.com");
  await user.selectOptions(input("userType"), role);
  await user.type(input("password"), "secret123");
  await user.selectOptions(input("department"), department);
  await user.click(screen.getByRole("button", { name: "Create user" }));
}

let post;
beforeEach(() => {
  vi.restoreAllMocks();
  vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === "/roles") return Promise.resolve(ROLES);
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  // StaffResponse, as POST /users/staff returns it.
  post = vi.spyOn(api, "post").mockResolvedValue({
    id: 31, username: "asha", name: "Asha Rao", email: "asha@example.com", userType: "RECRUITER",
    roleLabel: "Recruiter", active: true, verified: true, department: "Annotation",
  });
});

describe("AddUserModal — Java Auth Service contract", () => {
  it("lists roles from the bare GET /roles array, without the candidate role", async () => {
    renderModal();

    expect(await screen.findByRole("option", { name: "Management" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Recruiter" })).toHaveValue("RECRUITER");
    expect(screen.queryByRole("option", { name: "Candidate" })).not.toBeInTheDocument();
  });

  it("creates the user with the CreateStaffRequest fields, sending the selected role as userType", async () => {
    const user = userEvent.setup();
    const onClose = renderModal();
    await screen.findByRole("option", { name: "Recruiter" });

    await fillAndSubmit(user, { role: "RECRUITER" });

    await waitFor(() => expect(post).toHaveBeenCalled());
    const [path, payload] = post.mock.calls[0];
    expect(path).toBe("/users/staff");
    expect(payload).toEqual({
      name: "Asha Rao",
      username: "asha",
      email: "asha@example.com",
      userType: "RECRUITER",
      password: "secret123",
      department: "Annotation",
    });
    expect(payload).not.toHaveProperty("user_type");
    expect(await screen.findByText("User created")).toBeInTheDocument();
    expect(onClose).toHaveBeenCalled();
  });

  it("sends a null department when none is chosen", async () => {
    const user = userEvent.setup();
    renderModal();
    await screen.findByRole("option", { name: "Recruiter" });

    await fillAndSubmit(user, { role: "MANAGEMENT", department: "" });

    await waitFor(() => expect(post).toHaveBeenCalled());
    expect(post.mock.calls[0][1]).toMatchObject({ userType: "MANAGEMENT", department: null });
  });

  it("shows the Auth Service error and stays open when creation is refused", async () => {
    const user = userEvent.setup();
    post.mockRejectedValue(new Error("Username already exists"));
    const onClose = renderModal();
    await screen.findByRole("option", { name: "Recruiter" });

    await fillAndSubmit(user);

    expect(await screen.findByText("Username already exists")).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Create user" })).toBeEnabled();
  });
});
