import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import Roles from "../Roles.jsx";
import { api } from "../../lib/api.js";
import { ModalProvider } from "../../state/ModalContext.jsx";
import { ToastProvider } from "../../state/ToastContext.jsx";

const refreshMe = vi.fn();
vi.mock("../../state/AuthContext.jsx", () => ({
  useAuth: () => ({ role: "MANAGEMENT", refreshMe }),
}));

// Auth Service RolesController bodies: bare JSON arrays of RoleResponse
// { name, label, description, modules, admin, builtin, active, permissions }
// and ModuleResponse { key, label, description, nav }.
const ROLES = [
  {
    name: "MANAGEMENT", label: "Management", description: "Full administrative access.",
    modules: ["dashboard", "candidates"], admin: true, builtin: true, active: true,
    permissions: ["candidate.view", "job.manage", "user.manage"],
  },
  {
    name: "qa_lead", label: "QA Lead", description: "Reviews annotation quality.",
    modules: ["dashboard"], admin: false, builtin: false, active: true,
    permissions: ["candidate.view"],
  },
];
const MODULES = [
  { key: "dashboard", label: "Dashboard", description: "Overview tiles", nav: true },
  { key: "candidates", label: "Candidates", description: "Pipeline and profiles", nav: true },
];

function renderRoles() {
  return render(
    <ToastProvider>
      <ModalProvider>
        <Roles />
      </ModalProvider>
    </ToastProvider>
  );
}

function cardFor(label) {
  return screen.getByText(label).closest(".rounded-xl");
}

let get, post, put, del;

beforeEach(() => {
  vi.restoreAllMocks();
  refreshMe.mockReset();
  get = vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === "/roles") return Promise.resolve(ROLES);
    if (path === "/roles/modules") return Promise.resolve(MODULES);
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
  post = vi.spyOn(api, "post").mockResolvedValue({ ...ROLES[1], name: "recruiter_lead" });
  put = vi.spyOn(api, "put").mockResolvedValue(ROLES[1]);
  // DELETE /roles/{name} answers 204 No Content, which api.js resolves as null.
  del = vi.spyOn(api, "del").mockResolvedValue(null);
});

describe("Roles — Java Auth Service contract", () => {
  it("loads both bare-array responses and maps admin/builtin onto the cards", async () => {
    renderRoles();

    expect(await screen.findByText("Management")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/roles");
    expect(get).toHaveBeenCalledWith("/roles/modules");

    const management = cardFor("Management");
    expect(within(management).getByText("Admin")).toBeInTheDocument();
    expect(within(management).getByText("Built-in")).toBeInTheDocument();
    expect(within(management).queryByRole("button", { name: "Delete" })).not.toBeInTheDocument();
    expect(management).toHaveTextContent("2 of 2 modules");
    expect(management).toHaveTextContent("3 permissions");

    const custom = cardFor("QA Lead");
    expect(within(custom).queryByText("Admin")).not.toBeInTheDocument();
    expect(within(custom).getByText("Custom")).toBeInTheDocument();
    expect(within(custom).getByRole("button", { name: "Delete" })).toBeInTheDocument();
    expect(custom).toHaveTextContent("1 of 2 modules");
  });

  it("update sends the RoleUpsertRequest fields (admin, not is_admin) to PUT /roles/{name}", async () => {
    const user = userEvent.setup();
    renderRoles();
    await screen.findByText("QA Lead");

    await user.click(within(cardFor("QA Lead")).getByRole("button", { name: "Edit" }));
    const modal = document.querySelector(".modal");
    // ModuleResponse.description is what the picker shows
    expect(within(modal).getByText("Pipeline and profiles")).toBeInTheDocument();
    await user.click(within(modal).getByRole("checkbox", { name: /Candidates/ }));
    await user.click(within(modal).getByRole("button", { name: "Save Changes" }));

    await waitFor(() => expect(put).toHaveBeenCalled());
    const [path, payload] = put.mock.calls[0];
    expect(path).toBe("/roles/qa_lead");
    expect(payload).toEqual({
      label: "QA Lead",
      description: "Reviews annotation quality.",
      modules: ["dashboard", "candidates"],
      admin: false,
    });
    expect(payload).not.toHaveProperty("is_admin");
  });

  it("a built-in admin role opens with admin checked and locked", async () => {
    const user = userEvent.setup();
    renderRoles();
    await screen.findByText("Management");

    await user.click(within(cardFor("Management")).getByRole("button", { name: "Edit" }));
    const admin = within(document.querySelector(".modal")).getByRole("checkbox", { name: /Full admin access/ });
    expect(admin).toBeChecked();
    expect(admin).toBeDisabled();
  });

  it("create sends name, label, description, modules and admin to POST /roles", async () => {
    const user = userEvent.setup();
    renderRoles();
    await screen.findByText("Management");

    await user.click(screen.getByRole("button", { name: /Create Role/ }));
    const modal = document.querySelector(".modal");
    await user.type(modal.querySelector('input[name="name"]'), "recruiter_lead");
    await user.type(modal.querySelector('input[name="label"]'), "Recruiter Lead");
    await user.click(within(modal).getByRole("checkbox", { name: /Full admin access/ }));
    await user.click(within(modal).getByRole("button", { name: "Create Role" }));

    await waitFor(() => expect(post).toHaveBeenCalled());
    const [path, payload] = post.mock.calls[0];
    expect(path).toBe("/roles");
    expect(payload).toEqual({
      name: "recruiter_lead",
      label: "Recruiter Lead",
      description: "",
      modules: ["dashboard", "candidates"],
      admin: true,
    });
    expect(payload).not.toHaveProperty("is_admin");
  });

  it("delete calls DELETE /roles/{name} and handles the empty 204 response", async () => {
    const user = userEvent.setup();
    renderRoles();
    await screen.findByText("QA Lead");

    await user.click(within(cardFor("QA Lead")).getByRole("button", { name: "Delete" }));
    await user.click(within(document.querySelector(".modal")).getByRole("button", { name: "Delete" }));

    await waitFor(() => expect(del).toHaveBeenCalledWith("/roles/qa_lead"));
    expect(await screen.findByText("Role deleted")).toBeInTheDocument();
  });

  it("surfaces the Auth Service error message when a delete is refused", async () => {
    const user = userEvent.setup();
    del.mockRejectedValue(new Error("Built-in roles cannot be deleted"));
    renderRoles();
    await screen.findByText("QA Lead");

    await user.click(within(cardFor("QA Lead")).getByRole("button", { name: "Delete" }));
    await user.click(within(document.querySelector(".modal")).getByRole("button", { name: "Delete" }));

    expect(await screen.findByText("Built-in roles cannot be deleted")).toBeInTheDocument();
  });
});
