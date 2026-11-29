import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import CandidateActivate from "../CandidateActivate.jsx";
import { api } from "../../lib/api.js";
import { ToastProvider } from "../../state/ToastContext.jsx";

function renderActivate(initialEntry = "/candidate/activate?token=valid-test-token") {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <ToastProvider>
        <Routes>
          <Route path="/candidate/activate" element={<CandidateActivate />} />
          <Route path="/login" element={<div>Login Page</div>} />
        </Routes>
      </ToastProvider>
    </MemoryRouter>
  );
}

describe("CandidateActivate Page", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("shows missing token warning when no token is present in URL", () => {
    renderActivate("/candidate/activate");
    expect(screen.getByText(/Missing activation token in URL/i)).toBeInTheDocument();
  });

  it("activates account successfully with valid matching password", async () => {
    const postSpy = vi.spyOn(api, "post").mockResolvedValue({
      message: "Candidate account activated successfully",
    });

    const { container } = renderActivate("/candidate/activate?token=my-secret-token");

    const passwordInput = container.querySelector('input[name="password"]');
    const confirmInput = container.querySelector('input[name="confirmPassword"]');
    const submitBtn = screen.getByRole("button", { name: /Set Password & Activate/i });

    await userEvent.type(passwordInput, "StrongPass123!");
    await userEvent.type(confirmInput, "StrongPass123!");
    await userEvent.click(submitBtn);

    await waitFor(() => {
      expect(postSpy).toHaveBeenCalledWith("/auth/candidate/activate", {
        token: "my-secret-token",
        password: "StrongPass123!",
        confirmPassword: "StrongPass123!",
      });
    });

    expect(await screen.findByText(/Account Activated!/i)).toBeInTheDocument();
  });

  it("shows error message when activation API fails", async () => {
    vi.spyOn(api, "post").mockRejectedValue(new Error("Token has expired"));

    const { container } = renderActivate("/candidate/activate?token=expired-token");

    const passwordInput = container.querySelector('input[name="password"]');
    const confirmInput = container.querySelector('input[name="confirmPassword"]');
    const submitBtn = screen.getByRole("button", { name: /Set Password & Activate/i });

    await userEvent.type(passwordInput, "StrongPass123!");
    await userEvent.type(confirmInput, "StrongPass123!");
    await userEvent.click(submitBtn);

    const errorElements = await screen.findAllByText(/Token has expired/i);
    expect(errorElements.length).toBeGreaterThan(0);
  });

  it("renders CandidateActivate when unauthenticated via top-level App route without redirecting to login", async () => {
    const { default: App } = await import("../../App.jsx");
    const { AuthProvider } = await import("../../state/AuthContext.jsx");

    render(
      <MemoryRouter initialEntries={["/candidate/activate?token=test-app-token"]}>
        <AuthProvider>
          <ToastProvider>
            <App />
          </ToastProvider>
        </AuthProvider>
      </MemoryRouter>
    );

    expect(await screen.findByRole("heading", { name: /Activate Your Account/i })).toBeInTheDocument();
    expect(screen.queryByText(/Sign In/i)).toBeInTheDocument();
    expect(screen.queryByPlaceholderText(/Enter your username/i)).not.toBeInTheDocument();
  });
});
