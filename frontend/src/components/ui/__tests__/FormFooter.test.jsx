import React from "react";
import { render, screen, fireEvent } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import FormFooter from "../FormFooter.jsx";

describe("FormFooter component", () => {
  it("renders valid status message with success icon when isValid is true", () => {
    render(
      <FormFooter
        isValid={true}
        statusMessage="Ready to post requisition"
        submitLabel="Post Requirement"
      />
    );

    expect(screen.getByText("Ready to post requisition")).toBeInTheDocument();
  });

  it("renders attention warning message when isValid is false", () => {
    render(
      <FormFooter
        isValid={false}
        remainingCount={3}
      />
    );

    expect(
      screen.getByText("3 required fields still need attention")
    ).toBeInTheDocument();
  });

  it("handles Cancel and Submit button actions", () => {
    const onCancel = vi.fn();
    const onSubmit = vi.fn();

    render(
      <FormFooter
        onCancel={onCancel}
        onSubmit={onSubmit}
        cancelLabel="Discard"
        submitLabel="Create Requisition"
      />
    );

    const cancelBtn = screen.getByRole("button", { name: "Discard" });
    const submitBtn = screen.getByRole("button", { name: "Create Requisition" });

    fireEvent.click(cancelBtn);
    expect(onCancel).toHaveBeenCalledTimes(1);

    fireEvent.click(submitBtn);
    expect(onSubmit).toHaveBeenCalledTimes(1);
  });

  it("disables submit button when isSubmitDisabled or isSubmitting is true", () => {
    const onSubmit = vi.fn();
    const { rerender } = render(
      <FormFooter
        onSubmit={onSubmit}
        isSubmitDisabled={true}
        submitLabel="Save"
      />
    );

    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();

    rerender(
      <FormFooter
        onSubmit={onSubmit}
        isSubmitting={true}
        submitLabel="Save"
      />
    );

    expect(screen.getByRole("button")).toBeDisabled();
  });
});

