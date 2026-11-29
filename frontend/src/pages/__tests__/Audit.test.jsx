import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor, fireEvent } from "@testing-library/react";
import Audit from "../Audit.jsx";
import * as auditApi from "../../lib/auditApi.js";

vi.mock("../../lib/auditApi.js");

const mockEvents = [
  {
    id: 1,
    event_id: "evt-001",
    occurred_at: "2026-11-03T10:00:00Z",
    action: "JOB_CREATED",
    module: "JOB",
    source_service: "job-service",
    entity_type: "job",
    entity_id: "job-101",
    actor_name: "Recruiter One",
    actor_role: "RECRUITER",
    outcome: "SUCCESS",
    detail: "Requisition created",
    correlation_id: "corr-111",
  },
  {
    id: 2,
    event_id: "evt-002",
    occurred_at: "2026-11-03T10:30:00Z",
    action: "OFFER_LINK_ISSUED",
    module: "OFFER",
    source_service: "offer-service",
    entity_type: "offer",
    entity_id: "off-202",
    actor_name: "Recruiter One",
    actor_role: "RECRUITER",
    outcome: "SUCCESS",
    detail: "Offer link issued to candidate",
    correlation_id: "corr-222",
  },
];

describe("Audit Dashboard Page", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("renders page title, summary cards, and records table", async () => {
    auditApi.getAuditEvents.mockResolvedValueOnce(mockEvents);

    render(<Audit />);

    expect(screen.getByText("Audit Logs")).toBeInTheDocument();

    await waitFor(() => {
      expect(screen.getByText("JOB_CREATED")).toBeInTheDocument();
      expect(screen.getByText("OFFER_LINK_ISSUED")).toBeInTheDocument();
      expect(screen.getByText("Requisition created")).toBeInTheDocument();
    });

    // Check overview cards reflect current batch counts
    expect(screen.getByText("Active Batch Events")).toBeInTheDocument();
    expect(screen.getByText("Successful Actions")).toBeInTheDocument();
  });

  it("applies filters and resets to page 1", async () => {
    auditApi.getAuditEvents.mockResolvedValue(mockEvents);

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText("JOB_CREATED")).toBeInTheDocument();
    });

    const actionInput = screen.getByPlaceholderText(/e.g. JOB_CREATED/i);
    fireEvent.change(actionInput, { target: { value: "JOB_CREATED" } });

    const applyButton = screen.getByRole("button", { name: /Apply Filters/i });
    fireEvent.click(applyButton);

    await waitFor(() => {
      expect(auditApi.getAuditEvents).toHaveBeenCalledWith(
        expect.objectContaining({
          action: "JOB_CREATED",
          offset: 0,
        })
      );
    });
  });

  it("clears filters when Clear Filters button is clicked", async () => {
    auditApi.getAuditEvents.mockResolvedValue(mockEvents);

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText("JOB_CREATED")).toBeInTheDocument();
    });

    const actionInput = screen.getByPlaceholderText(/e.g. JOB_CREATED/i);
    fireEvent.change(actionInput, { target: { value: "JOB_CREATED" } });

    const clearButton = screen.getByRole("button", { name: /Clear Filters/i });
    fireEvent.click(clearButton);

    await waitFor(() => {
      expect(actionInput.value).toBe("");
    });
  });

  it("opens Detail Drawer when View button is clicked", async () => {
    auditApi.getAuditEvents.mockResolvedValueOnce(mockEvents);
    auditApi.getAuditEventById.mockResolvedValueOnce({
      ...mockEvents[0],
      detail: "Full detailed description of the job creation",
      metadata: { department: "Engineering" },
    });

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText("JOB_CREATED")).toBeInTheDocument();
    });

    const viewButtons = screen.getAllByRole("button", { name: /^View$/i });
    fireEvent.click(viewButtons[0]);

    await waitFor(() => {
      expect(auditApi.getAuditEventById).toHaveBeenCalledWith("evt-001");
      expect(screen.getByText("Audit Event Details")).toBeInTheDocument();
      expect(screen.getByText("Full detailed description of the job creation")).toBeInTheDocument();
    });

    const closeBtn = screen.getByLabelText("Close drawer");
    fireEvent.click(closeBtn);

    await waitFor(() => {
      expect(screen.queryByText("Full detailed description of the job creation")).not.toBeInTheDocument();
    });
  });

  it("copies correlation ID to clipboard when copy button is clicked", async () => {
    auditApi.getAuditEvents.mockResolvedValueOnce(mockEvents);

    const writeTextMock = vi.fn().mockResolvedValue();
    Object.assign(navigator, {
      clipboard: {
        writeText: writeTextMock,
      },
    });

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText("corr-111")).toBeInTheDocument();
    });

    const copyBtns = screen.getAllByLabelText("Copy correlation ID");
    fireEvent.click(copyBtns[0]);

    expect(writeTextMock).toHaveBeenCalledWith("corr-111");
  });

  it("displays empty state when no events are returned", async () => {
    auditApi.getAuditEvents.mockResolvedValueOnce([]);

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText("No matching business audit events recorded.")).toBeInTheDocument();
    });
  });

  it("displays error box when API request fails", async () => {
    auditApi.getAuditEvents.mockRejectedValueOnce(new Error("Network drop"));

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText(/Network drop/i)).toBeInTheDocument();
    });
  });

  it("switches between Audit Logs and Application Flow View", async () => {
    auditApi.getAuditEvents.mockResolvedValueOnce(mockEvents);

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText("JOB_CREATED")).toBeInTheDocument();
    });

    const flowTab = screen.getByRole("button", { name: /Application Flow View/i });
    fireEvent.click(flowTab);

    expect(screen.getByText("Talent Hiring Lifecycle Flow")).toBeInTheDocument();
    expect(screen.getByText("Hiring Pipeline Progress")).toBeInTheDocument();
    expect(screen.getByText("Chronological Flow History")).toBeInTheDocument();
  });

  it("displays failed audit events and increments failed cards correctly", async () => {
    const failedEvents = [
      ...mockEvents,
      {
        id: 3,
        event_id: "evt-003",
        occurred_at: "2026-11-03T11:00:00Z",
        action: "JOB_STATUS_CHANGE_FAILED",
        module: "JOB",
        source_service: "job-service",
        entity_type: "job",
        entity_id: "job-101",
        actor_name: "Recruiter One",
        actor_role: "RECRUITER",
        outcome: "FAILED",
        detail: "Cannot transition job status from CLOSED to ACTIVE",
        correlation_id: "corr-333",
      },
    ];
    auditApi.getAuditEvents.mockResolvedValueOnce(failedEvents);

    render(<Audit />);

    await waitFor(() => {
      expect(screen.getByText("JOB_STATUS_CHANGE_FAILED")).toBeInTheDocument();
      expect(screen.getByText("FAILED")).toBeInTheDocument();
      expect(screen.getByText("1 exceptions detected")).toBeInTheDocument();
    });
  });
});

