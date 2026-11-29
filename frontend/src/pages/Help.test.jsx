import { render, screen, fireEvent } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

const mockToast = vi.fn();
vi.mock("../state/ToastContext.jsx", () => ({
  useToast: () => mockToast,
}));

vi.mock("../state/AuthContext.jsx", () => ({
  useAuth: () => ({
    user: { name: "System Administrator", user_type: "SYSTEM_ADMIN" },
  }),
}));

import Help from "./Help.jsx";

describe("Help & Support Center Page", () => {
  it("renders the hero banner, workflow guides, FAQs, and support form", () => {
    render(<Help />);

    expect(screen.getByText("HAN ATS Knowledge & Support Hub")).toBeInTheDocument();
    expect(screen.getByText("How can we assist your hiring today?")).toBeInTheDocument();
    expect(screen.getByText("Job Requisitions & Headcount Management")).toBeInTheDocument();
    expect(screen.getByText("Candidate Submissions & Resume Auto-fill")).toBeInTheDocument();
    expect(screen.getByText("Frequently Asked Questions")).toBeInTheDocument();
    expect(screen.getByText("Direct Technical Assistance")).toBeInTheDocument();
  });

  it("filters guides and FAQs when typing in the search bar", () => {
    render(<Help />);

    const searchInput = screen.getByPlaceholderText("Search guides, workflow steps, or FAQs...");
    fireEvent.change(searchInput, { target: { value: "duplicate" } });

    // FAQ about duplicate candidate should be present
    expect(screen.getByText(/How does duplicate candidate detection work\?/i)).toBeInTheDocument();
    // Non-matching guides should be filtered out
    expect(screen.queryByText("Interview Scheduling & Scorecards")).not.toBeInTheDocument();
  });

  it("expands FAQ answers when accordion question is clicked", () => {
    render(<Help />);

    const question = screen.getByText("How does duplicate candidate detection work?");
    fireEvent.click(question);

    expect(
      screen.getByText(/When a new candidate is added, the system checks whether the email address or phone number already exists/i)
    ).toBeInTheDocument();
  });

  it("validates and submits a support ticket request", async () => {
    render(<Help />);

    const submitBtn = screen.getByRole("button", { name: /submit support request/i });
    fireEvent.click(submitBtn);

    // Toast error when fields are empty
    expect(mockToast).toHaveBeenCalledWith("Please provide both a subject and details for your request.", "err");

    // Fill in fields
    const subjectInput = screen.getByPlaceholderText("e.g. Need assistance linking recruiter desk");
    const descTextarea = screen.getByPlaceholderText("Provide context or steps to reproduce the blocker...");

    fireEvent.change(subjectInput, { target: { value: "Requisition assignment issue" } });
    fireEvent.change(descTextarea, { target: { value: "Cannot assign recruiter to sde requirement." } });

    fireEvent.click(submitBtn);

    await vi.waitFor(() => {
      expect(mockToast).toHaveBeenCalledWith("Support request submitted successfully. A ticket ID has been generated.");
    });
  });
});
