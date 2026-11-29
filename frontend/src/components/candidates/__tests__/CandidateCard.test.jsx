import React from "react";
import { render, screen, fireEvent } from "@testing-library/react";
import { describe, it, expect, vi } from "vitest";
import CandidateCard from "../CandidateCard.jsx";

describe("CandidateCard component", () => {
  const baseItem = {
    id: "app-101",
    candidateId: 42,
    applicationId: "app-101",
    jobId: "job-202",
    name: "Priya Sharma",
    currentCompany: "Infosys",
    role: "Senior React Developer",
    position: "Senior React Developer",
    client: "Google",
    department: "Frontend Engineering",
    hiringManager: "Vikram Mehta",
    experience: "5",
    email: "priya@example.com",
    mobile: "+91 9876543210",
    status: "L1_SCHEDULED",
    dateCreated: "2026-10-15T10:00:00Z",
    resumePresent: true,
    candidate: { id: 42, name: "Priya Sharma" },
    application: { id: "app-101", jobId: "job-202", status: "L1_SCHEDULED" },
  };

  it("renders candidate information accurately", () => {
    render(<CandidateCard item={baseItem} />);

    expect(screen.getByText("Priya Sharma")).toBeInTheDocument();
    expect(screen.getByText("Infosys")).toBeInTheDocument();
    expect(screen.getByText("App #app-101")).toBeInTheDocument();
    expect(screen.getByText("Job #job-202")).toBeInTheDocument();
    expect(screen.getByText("Senior React Developer")).toBeInTheDocument();
    expect(screen.getByText("• Google")).toBeInTheDocument();
    expect(screen.getByText("5 yrs exp")).toBeInTheDocument();
    expect(screen.getByText("priya@example.com")).toBeInTheDocument();
    expect(screen.getByText("+91 9876543210")).toBeInTheDocument();
    expect(screen.getByText("Frontend Engineering")).toBeInTheDocument();
    expect(screen.getByText("Vikram Mehta")).toBeInTheDocument();
    expect(screen.getByText("L1 SCHEDULED")).toBeInTheDocument();
  });

  it("handles candidate selection checkbox toggle", () => {
    const onToggleSelect = vi.fn();
    render(
      <CandidateCard
        item={baseItem}
        canBulk={true}
        isSelected={false}
        onToggleSelect={onToggleSelect}
      />
    );

    const checkbox = screen.getByRole("checkbox", {
      name: "Select candidate Priya Sharma",
    });
    expect(checkbox).not.toBeChecked();

    fireEvent.click(checkbox);
    expect(onToggleSelect).toHaveBeenCalledWith(true);
  });

  it("triggers onViewDetails when clicking candidate name or App link", () => {
    const onViewDetails = vi.fn();
    render(<CandidateCard item={baseItem} onViewDetails={onViewDetails} />);

    fireEvent.click(screen.getByRole("button", { name: "Priya Sharma" }));
    expect(onViewDetails).toHaveBeenCalledWith(42, "app-101");

    fireEvent.click(screen.getByText("App #app-101"));
    expect(onViewDetails).toHaveBeenCalledTimes(2);
  });

  it("triggers onOpenStatus when status is actionable", () => {
    const onOpenStatus = vi.fn();
    render(
      <CandidateCard
        item={baseItem}
        canMove={true}
        isStatusActionable={() => true}
        onOpenStatus={onOpenStatus}
      />
    );

    const statusBtn = screen.getByTitle("Move this application (#job-202)");
    fireEvent.click(statusBtn);
    expect(onOpenStatus).toHaveBeenCalledWith(baseItem.candidate, baseItem.application);
  });

  it("handles edit, resume download, salary insight, and rate card actions", () => {
    const onEdit = vi.fn();
    const onDownloadResume = vi.fn();
    const onSalaryInsight = vi.fn();
    const onRateCard = vi.fn();

    render(
      <CandidateCard
        item={baseItem}
        canEdit={true}
        canRateCard={true}
        onEdit={onEdit}
        onDownloadResume={onDownloadResume}
        onSalaryInsight={onSalaryInsight}
        onRateCard={onRateCard}
      />
    );

    fireEvent.click(screen.getByTitle("Edit candidate"));
    expect(onEdit).toHaveBeenCalledWith(42);

    fireEvent.click(screen.getByTitle("Download résumé"));
    expect(onDownloadResume).toHaveBeenCalledWith(42);

    fireEvent.click(screen.getByTitle("Salary insight (market)"));
    expect(onSalaryInsight).toHaveBeenCalledWith(baseItem);

    fireEvent.click(screen.getByTitle("Rate card"));
    expect(onRateCard).toHaveBeenCalledWith(baseItem.candidate, "app-101");
  });

  it("gracefully displays candidates without an application", () => {
    const itemWithoutApp = {
      ...baseItem,
      id: "cand-42",
      applicationId: null,
      jobId: null,
      status: null,
      application: null,
    };

    render(<CandidateCard item={itemWithoutApp} />);

    expect(screen.getByText("No application")).toBeInTheDocument();
    expect(screen.getByText("No App")).toBeInTheDocument();
  });
});
