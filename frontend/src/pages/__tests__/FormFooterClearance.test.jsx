import React from "react";
import { render, screen } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import { Modal, ConfirmModal } from "../../components/ui/Modal.jsx";

describe("Form and Modal Footer Clearance & Structure", () => {
  it("renders Modal with separated header, scrollable body, and sticky footer", () => {
    const onClose = vi.fn();
    render(
      <Modal
        title="Candidate Profile Review"
        subtitle="Verification required"
        onClose={onClose}
        footer={<button type="button">Submit Feedback</button>}
      >
        <div data-testid="tall-content" style={{ height: "1200px" }}>
          <p>Long form content with multiple fields...</p>
        </div>
      </Modal>
    );

    const modalEl = document.querySelector(".modal");
    const headEl = document.querySelector(".modal-head");
    const bodyEl = document.querySelector(".modal-body");
    const footEl = document.querySelector(".modal-foot");

    expect(modalEl).toBeInTheDocument();
    expect(headEl).toBeInTheDocument();
    expect(bodyEl).toBeInTheDocument();
    expect(footEl).toBeInTheDocument();

    expect(screen.getByText("Candidate Profile Review")).toBeInTheDocument();
    expect(screen.getByText("Submit Feedback")).toBeInTheDocument();
  });

  it("renders ConfirmModal with proper structure and accessible action buttons", () => {
    const onClose = vi.fn();
    const onConfirm = vi.fn();

    render(
      <ConfirmModal
        title="Confirm Application Status Change"
        message="Are you sure you want to advance this candidate?"
        confirmLabel="Advance"
        danger={false}
        onClose={onClose}
        onConfirm={onConfirm}
      />
    );

    expect(screen.getByText("Confirm Application Status Change")).toBeInTheDocument();
    expect(screen.getByText("Are you sure you want to advance this candidate?")).toBeInTheDocument();

    const cancelBtn = screen.getByRole("button", { name: "Cancel" });
    const advanceBtn = screen.getByRole("button", { name: "Advance" });

    expect(cancelBtn).toBeInTheDocument();
    expect(advanceBtn).toBeInTheDocument();
  });
});

