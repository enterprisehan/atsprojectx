import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import Users from "../Users.jsx";
import { api } from "../../lib/api.js";
import { ModalProvider } from "../../state/ModalContext.jsx";
import { ToastProvider } from "../../state/ToastContext.jsx";

vi.mock("../../state/AuthContext.jsx", () => ({
  useAuth: () => ({ has: () => true }),
}));

// Auth Service GET /users/staff?page&size: a bare PagedResponse<StaffResponse>
// { items, total, page (1-based), size, pages }, StaffResponse being
// { id, username, name, email, userType, roleLabel, active, verified, department }.
function staffPage(page, items, { total = 23, pages = 3 } = {}) {
  return { items, total, page, size: 10, pages };
}

const PAGE_1 = staffPage(1, [
  {
    id: 11, username: "asha", name: "Asha Rao", email: "asha@example.com", userType: "RECRUITER",
    roleLabel: "Recruiter", active: true, verified: true, department: "Annotation",
  },
  {
    id: 12, username: "old.hm", name: "Old Manager", email: "old@example.com", userType: "HIRING_MANAGER",
    roleLabel: "Hiring Manager", active: false, verified: true, department: null,
  },
]);
const PAGE_2 = staffPage(2, [
  {
    id: 21, username: "ravi", name: "Ravi Kumar", email: "ravi@example.com", userType: "MANAGEMENT",
    roleLabel: "Management", active: true, verified: true, department: "Corporate",
  },
]);

function renderUsers() {
  return render(
    <ToastProvider>
      <ModalProvider>
        <Users />
      </ModalProvider>
    </ToastProvider>
  );
}

const rowOf = (name) => screen.getByText(name).closest("tr");

let get;
beforeEach(() => {
  vi.restoreAllMocks();
  get = vi.spyOn(api, "get").mockImplementation((path) => {
    if (path === "/users/staff?page=1&size=10") return Promise.resolve(PAGE_1);
    if (path === "/users/staff?page=2&size=10") return Promise.resolve(PAGE_2);
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
});

describe("Users — Java Auth Service staff page", () => {
  it("renders the bare PagedResponse items with roleLabel and active", async () => {
    renderUsers();

    expect(await screen.findByText("Asha Rao")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/users/staff?page=1&size=10");

    const asha = rowOf("Asha Rao");
    expect(within(asha).getByText("@asha")).toBeInTheDocument();
    expect(within(asha).getByText("asha@example.com")).toBeInTheDocument();
    expect(within(asha).getByText("Recruiter")).toBeInTheDocument();
    expect(within(asha).getByText("Annotation")).toBeInTheDocument();
    expect(within(asha).getByText("Active")).toBeInTheDocument();

    const old = rowOf("Old Manager");
    expect(within(old).getByText("Hiring Manager")).toBeInTheDocument();
    expect(within(old).getByText("Inactive")).toBeInTheDocument();
    expect(within(old).getByText("—")).toBeInTheDocument();
  });

  it("reads page, pages and total from the PagedResponse and requests the next page", async () => {
    const user = userEvent.setup();
    renderUsers();
    await screen.findByText("Asha Rao");

    expect(screen.getByText(/Total records:/)).toHaveTextContent("Total records: 23");
    expect(screen.getByText(/^Page/)).toHaveTextContent("Page 1 of 3");

    // The pager's previous/next buttons are icon-only, next to the "Page x of y" text.
    const pagerButtons = () => screen.getByText(/^Page/).parentElement.parentElement.querySelectorAll("button");
    const [previous, next] = pagerButtons();
    expect(previous).toBeDisabled(); // page 1 of 3
    expect(next).toBeEnabled();
    await user.click(next);

    expect(await screen.findByText("Ravi Kumar")).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/users/staff?page=2&size=10");
    expect(screen.getByText(/^Page/)).toHaveTextContent("Page 2 of 3");
  });

  it("keeps the set-department action wired to the row's user", async () => {
    const user = userEvent.setup();
    renderUsers();
    await screen.findByText("Asha Rao");

    await user.click(within(rowOf("Asha Rao")).getByTitle("Set department"));
    expect(await screen.findByText("Set department — Asha Rao")).toBeInTheDocument();
  });

  it("shows the error when the staff list is refused", async () => {
    get.mockRejectedValue(new Error("You do not have permission to perform this action."));
    renderUsers();

    expect(await screen.findByText(/do not have permission/)).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText("Asha Rao")).not.toBeInTheDocument());
  });
});
