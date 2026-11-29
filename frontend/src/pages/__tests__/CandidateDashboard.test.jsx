import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import CandidateDashboard from "../CandidateDashboard.jsx";
import { api } from "../../lib/api.js";

const mockLogout = vi.fn();

vi.mock("../../state/AuthContext.jsx", () => ({
  useAuth: () => ({
    user: {
      name: "Rahul Sharma",
      username: "rahul@example.com",
      email: "rahul@example.com",
      userType: "CANDIDATE",
      role: "CANDIDATE",
    },
    logout: mockLogout,
  }),
}));

const mockApplications = [
  {
    id: "app-uuid-1",
    candidateId: 101,
    candidateName: "Rahul Sharma",
    jobId: "job-uuid-1",
    jobTitle: "Senior Java Developer",
    status: "SCREENING_SELECTED",
    createdAt: "2026-05-10T10:00:00Z",
    updatedAt: "2026-05-10T12:00:00Z",
  },
  {
    id: "app-uuid-2",
    candidateId: 101,
    candidateName: "Rahul Sharma",
    jobId: "job-uuid-2",
    jobTitle: "Fullstack Engineer",
    status: "SELECTED",
    createdAt: "2026-05-12T10:00:00Z",
    updatedAt: "2026-05-12T14:00:00Z",
  },
];

describe("CandidateDashboard Page", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("renders candidate welcome header and applications list", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: mockApplications,
    });

    render(
      <MemoryRouter>
        <CandidateDashboard />
      </MemoryRouter>
    );

    expect(screen.getByText(/Welcome, Rahul Sharma!/i)).toBeInTheDocument();

    await waitFor(() => {
      expect(screen.getByText("Senior Java Developer")).toBeInTheDocument();
      expect(screen.getByText("SCREENING_SELECTED")).toBeInTheDocument();
      expect(screen.getByText("Fullstack Engineer")).toBeInTheDocument();
      expect(screen.getByText("SELECTED")).toBeInTheDocument();
    });
  });

  it("renders candidate projected status label when present", async () => {
    const projectedApplications = [
      {
        id: "app-uuid-3",
        candidateId: 101,
        candidateName: "Rahul Sharma",
        jobId: "job-uuid-3",
        jobTitle: "Lead DevOps Architect",
        status: "SHORTLISTED",
        statusLabel: "Shortlisted",
        createdAt: "2026-05-15T10:00:00Z",
        updatedAt: "2026-05-15T12:00:00Z",
      },
    ];

    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: projectedApplications,
    });

    render(
      <MemoryRouter>
        <CandidateDashboard />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText("Lead DevOps Architect")).toBeInTheDocument();
      expect(screen.getByText("Shortlisted")).toBeInTheDocument();
    });
  });

  it("renders empty state when candidate has no applications", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: [],
    });

    render(
      <MemoryRouter>
        <CandidateDashboard />
      </MemoryRouter>
    );

    expect(await screen.findByText(/No active job applications found/i)).toBeInTheDocument();
  });
});
