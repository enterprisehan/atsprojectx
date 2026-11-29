import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const put = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), put: (...a) => put(...a) },
}));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => vi.fn() }));

import AssignRecruitersModal from "./AssignRecruitersModal.jsx";

// Bare Auth Service picker bodies, exactly as UserOptionsResponse serializes.
const RECRUITER_OPTIONS = {
  options: [
    { id: 21, name: "Asha Rao", username: "asha", email: "asha@x.test", active: true, department: "Annotation" },
    { id: 22, name: "Ravi Kumar", username: "ravi", email: "ravi@x.test", active: true, department: "Annotation" },
    { id: 23, name: "Old Account", username: "old", email: "old@x.test", active: false, department: "Annotation" },
  ],
  matchedDepartment: true,
};
const HM_OPTIONS = {
  options: [{ id: 5, name: "Meera Iyer", username: "meera", email: "meera@x.test", active: true, department: null }],
  matchedDepartment: false,
};

// Bare JobResponse from GET /jobs/{id}.
const FULL_JOB = {
  id: "job-1", client: "Han Digital", title: "Process Associate", description: "Annotation work",
  department: "Annotation", location: "Chennai", employmentType: "FULL_TIME", workMode: "ONSITE",
  numberOfPositions: 2, requiredSkills: ["Annotation"], hiringManagerUserId: 5,
  recruiters: [{ recruiterUserId: 21 }, { recruiterUserId: 22 }],
};
// The list row the modal is opened with — deliberately stale, so the test proves
// the full GET body is what seeds the selection.
const LIST_ROW = { id: "job-1", role: "Process Associate", department: "Annotation", recruiters: [], hiringManagerUserId: null };

beforeEach(() => {
  get.mockReset(); put.mockReset();
  get.mockImplementation((path) => {
    if (path.startsWith("/users/recruiter-options")) return Promise.resolve(RECRUITER_OPTIONS);
    if (path.startsWith("/users/hiring-manager-options")) return Promise.resolve(HM_OPTIONS);
    if (path === "/jobs/job-1") return Promise.resolve(FULL_JOB);
    return Promise.reject(new Error(`unexpected GET ${path}`));
  });
});

const renderModal = () => render(<AssignRecruitersModal job={LIST_ROW} onClose={vi.fn()} />);

describe("AssignRecruitersModal", () => {
  it("populates both pickers from the bare Auth Service response", async () => {
    renderModal();
    expect(await screen.findByRole("option", { name: "Meera Iyer (@meera)" })).toBeInTheDocument();
    expect(screen.getByRole("checkbox", { name: /Asha Rao/ })).toBeInTheDocument();
    expect(screen.getByRole("checkbox", { name: /Old Account/ })).toBeDisabled();
    expect(get).toHaveBeenCalledWith("/users/recruiter-options?department=Annotation");
    expect(get).toHaveBeenCalledWith("/users/hiring-manager-options?department=Annotation");
  });

  it("honours matchedDepartment per picker", async () => {
    renderModal();
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    expect(screen.getByText("No hiring managers are tagged as Annotation yet — showing everyone.")).toBeInTheDocument();
    expect(screen.queryByText("No recruiters are tagged as Annotation yet — showing everyone.")).not.toBeInTheDocument();
  });

  it("pre-selects the existing assignment from the bare GET /jobs/{id} body", async () => {
    renderModal();
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });
    expect(screen.getByRole("combobox")).toHaveValue("5");
    expect(screen.getByRole("checkbox", { name: /Asha Rao/ })).toBeChecked();
    expect(screen.getByRole("checkbox", { name: /Ravi Kumar/ })).toBeChecked();
    expect(screen.getByText("2 selected")).toBeInTheDocument();
  });

  it("saves integer ids, including a cleared hiring manager", async () => {
    const user = userEvent.setup();
    put.mockResolvedValue(FULL_JOB);
    renderModal();
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });

    await user.selectOptions(screen.getByRole("combobox"), "");
    await user.click(screen.getByRole("checkbox", { name: /Asha Rao/ }));
    await user.click(screen.getByRole("button", { name: "Save assignment" }));

    await waitFor(() => expect(put).toHaveBeenCalled());
    const [path, payload] = put.mock.calls[0];
    expect(path).toBe("/jobs/job-1");
    expect(payload.hiringManagerUserId).toBeNull();
    expect(payload.recruiterUserIds).toEqual([22]);
    expect(payload.title).toBe("Process Associate");
  });

  it("selects a hiring manager and recruiters as integers", async () => {
    const user = userEvent.setup();
    get.mockImplementation((path) => {
      if (path.startsWith("/users/recruiter-options")) return Promise.resolve(RECRUITER_OPTIONS);
      if (path.startsWith("/users/hiring-manager-options")) return Promise.resolve(HM_OPTIONS);
      return Promise.resolve({ ...FULL_JOB, hiringManagerUserId: null, recruiters: [] });
    });
    put.mockResolvedValue(FULL_JOB);
    renderModal();
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });

    await user.selectOptions(screen.getByRole("combobox"), "5");
    await user.click(screen.getByRole("checkbox", { name: /Ravi Kumar/ }));
    await user.click(screen.getByRole("checkbox", { name: /Asha Rao/ }));
    await user.click(screen.getByRole("button", { name: "Save assignment" }));

    await waitFor(() => expect(put).toHaveBeenCalled());
    const payload = put.mock.calls[0][1];
    expect(payload.hiringManagerUserId).toBe(5);
    expect(payload.recruiterUserIds).toEqual([22, 21]);
    expect(payload.engagement).toBeNull();
  });

  it("preserves engagement, jdDocumentId, and applicationQuestions for FREELANCER jobs", async () => {
    const user = userEvent.setup();
    const freelancerJob = {
      ...FULL_JOB,
      employmentType: "FREELANCER",
      jdDocumentId: "doc-123",
      applicationQuestions: { portfolio: "Link?" },
      engagement: {
        pricingModel: { code: "FIXED_PRICE", label: "Fixed price", active: true, attributes: {} },
        paymentBasis: { code: "ON_COMPLETION", label: "On completion", active: true, attributes: {} },
        engagementType: { code: "PROJECT_BASED", label: "Project-based", active: true, attributes: {} },
        availability: [{ code: "FULL_TIME_AVAILABILITY", label: "Full-time", active: true, attributes: {} }],
        expectedHoursPerWeek: null,
        projectOverview: "Build portal",
        projectScope: "Frontend + API",
        deliverables: ["Rate card UI"],
        acceptanceCriteria: ["Passes tests"],
        milestones: [],
        expectedStartDate: "2026-11-15",
        expectedEndDate: "2026-12-15",
        engagementOngoing: false,
        timezoneOverlap: "IST",
        availabilityNotes: null,
      },
    };
    get.mockImplementation((path) => {
      if (path.startsWith("/users/recruiter-options")) return Promise.resolve(RECRUITER_OPTIONS);
      if (path.startsWith("/users/hiring-manager-options")) return Promise.resolve(HM_OPTIONS);
      return Promise.resolve(freelancerJob);
    });
    put.mockResolvedValue(freelancerJob);
    renderModal();
    await screen.findByRole("option", { name: "Meera Iyer (@meera)" });

    await user.click(screen.getByRole("button", { name: "Save assignment" }));

    await waitFor(() => expect(put).toHaveBeenCalled());
    const payload = put.mock.calls[0][1];
    expect(payload.jdDocumentId).toBe("doc-123");
    expect(payload.applicationQuestions).toEqual({ portfolio: "Link?" });
    expect(payload.engagement).toEqual({
      pricingModel: "FIXED_PRICE",
      paymentBasis: "ON_COMPLETION",
      engagementType: "PROJECT_BASED",
      availability: ["FULL_TIME_AVAILABILITY"],
      expectedHoursPerWeek: null,
      projectOverview: "Build portal",
      projectScope: "Frontend + API",
      deliverables: ["Rate card UI"],
      acceptanceCriteria: ["Passes tests"],
      milestones: [],
      expectedStartDate: "2026-11-15",
      expectedEndDate: "2026-12-15",
      engagementOngoing: false,
      timezoneOverlap: "IST",
      availabilityNotes: null,
    });
  });
});
