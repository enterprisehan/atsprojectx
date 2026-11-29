import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
const toast = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: { get: (...a) => get(...a), post: (...a) => post(...a) },
}));
vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => toast }));

import { ApiError } from "../lib/api.js";
import InterviewModal from "./InterviewModal.jsx";

const wrap = (data) => ({ status: "success", message: null, data });

// Two staff users returned by the recruiter-options mock.
const STAFF = [
  { id: 10, name: "Panel One", email: "Panel.One@Example.com", department: "Engineering" },
  { id: 11, name: "Panel Two", email: "panel.two@example.com", department: "QA" },
];

function routes() {
  return (path) => {
    if (path === "/candidates/search?size=100") {
      return Promise.resolve(wrap({
        items: [
          { id: 501, name: "Priya S", position: "Annotator" },
          { id: 502, name: "Aarav Chopra", position: "DevOps Engineer" },
        ],
      }));
    }
    if (path === "/applications/by-candidate/501") {
      return Promise.resolve(wrap([
        { id: "app-1", candidateId: 501, jobId: "job-1", status: "L1_SCHEDULE", duplicate: false },
        { id: "app-2", candidateId: 501, jobId: "job-2", status: "SCREENING", duplicate: false },
      ]));
    }
    if (path === "/jobs/job-1") return Promise.resolve({ id: "job-1", title: "Process Associate" });
    if (path === "/jobs/job-2") return Promise.resolve({ id: "job-2", title: "QA Analyst" });
    // Staff endpoints for the attendee multi-select dropdown.
    if (path === "/users/attendee-options" || path === "/users/recruiter-options") {
      return Promise.resolve(wrap({ options: STAFF }));
    }
    if (path === "/users/hiring-manager-options") {
      return Promise.resolve(wrap({ options: [] }));
    }
    return Promise.reject(new Error(`unexpected GET ${path}`));
  };
}

beforeEach(() => {
  get.mockReset();
  post.mockReset();
  toast.mockReset();
  get.mockImplementation(routes());
  post.mockResolvedValue(wrap({ id: "iv-1" }));
});

const input = (container, name) => container.querySelector(`[name="${name}"]`);
const type = (el, value) => fireEvent.change(el, { target: { value } });

/**
 * Fill every required field. Attendees are now selected via the multi-select
 * dropdown: open it, click the two staff members, then close it.
 */
async function fillCommon(container) {
  await screen.findByRole("option", { name: "Priya S \u2014 Annotator" });
  type(screen.getByLabelText("Candidate *"), "501");
  await screen.findByRole("option", { name: "Process Associate \u2014 L1-SCHEDULE" });
  type(screen.getByLabelText("Application *"), "app-1");
  type(input(container, "subject"), "Backend engineer \u2014 L1");
  type(input(container, "startDate"), "2026-10-12");
  type(input(container, "startTime"), "10:00");
  type(input(container, "endTime"), "11:00");

  // Wait for staff to load, then open the attendee dropdown.
  await waitFor(() => {
    const trigger = container.querySelector("#iv-attendees-trigger");
    expect(trigger).toBeTruthy();
    return trigger;
  });
  fireEvent.click(container.querySelector("#iv-attendees-trigger"));

  // Both staff options appear as role="option" inside the open panel.
  await screen.findByRole("option", { name: /Panel One/i });
  fireEvent.click(screen.getByRole("option", { name: /Panel One/i }));
  fireEvent.click(screen.getByRole("option", { name: /Panel Two/i }));

  // Close the panel.
  fireEvent.click(screen.getByRole("button", { name: /Done/i }));
}

const submit = () => fireEvent.click(screen.getByRole("button", { name: "Schedule" }));

describe("InterviewModal \u2014 application picker", () => {
  it("lists the selected candidate's applications with job title and status", async () => {
    render(<InterviewModal onClose={vi.fn()} />);

    await screen.findByRole("option", { name: "Priya S \u2014 Annotator" });
    type(screen.getByLabelText("Candidate *"), "501");

    expect(await screen.findByRole("option", { name: "Process Associate \u2014 L1-SCHEDULE" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "QA Analyst \u2014 SCREENING" })).toBeInTheDocument();
    expect(get).toHaveBeenCalledWith("/applications/by-candidate/501");
  });

  it("submits the chosen applicationId \u2014 never candidateId/jobId \u2014 as camelCase", async () => {
    const onClose = vi.fn();
    const { container } = render(<InterviewModal onClose={onClose} />);
    await fillCommon(container);
    type(screen.getByLabelText("Meeting URL"), "https://meet.example.com/abc");

    submit();

    await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
    const [path, body] = post.mock.calls[0];
    expect(path).toBe("/interviews");
    expect(body).toMatchObject({
      applicationId: "app-1",
      subject: "Backend engineer \u2014 L1",
      startDate: "2026-10-12",
      startTime: "10:00",
      endDate: null,
      endTime: "11:00",
      attendees: ["Panel.One@Example.com", "panel.two@example.com"],
      round: "L1 Interview",
      mode: "ONLINE",
      location: null,
      joinUrl: "https://meet.example.com/abc",
      instructions: null,
    });
    for (const key of ["candidateId", "jobId", "tenantId", "creatorUserId", "candidate_id"]) {
      expect(body).not.toHaveProperty(key);
    }
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(toast).toHaveBeenCalledWith("Interview scheduled");
  });

  it("OFFLINE shows a Location field instead of the meeting URL and sends location", async () => {
    const { container } = render(<InterviewModal onClose={vi.fn()} />);
    await fillCommon(container);

    type(screen.getByLabelText("Mode"), "OFFLINE");
    expect(screen.queryByLabelText("Meeting URL")).not.toBeInTheDocument();
    type(screen.getByLabelText("Location"), "Conference Room A");

    submit();

    await waitFor(() => expect(post).toHaveBeenCalledTimes(1));
    expect(post.mock.calls[0][1]).toMatchObject({ mode: "OFFLINE", location: "Conference Room A", joinUrl: null });
  });

  it("shows the backend error and stays open when scheduling fails", async () => {
    post.mockRejectedValue(new ApiError("Application app-1 was not found.", 400, undefined, "APPLICATION_NOT_FOUND"));
    const onClose = vi.fn();
    const { container } = render(<InterviewModal onClose={onClose} />);
    await fillCommon(container);

    submit();

    await waitFor(() => expect(toast).toHaveBeenCalledWith("Application app-1 was not found.", "err"));
    expect(onClose).not.toHaveBeenCalled();
  });

  it("explains a 503 from Interview Service", async () => {
    post.mockRejectedValue(new ApiError("down", 503, undefined, "SERVICE_UNAVAILABLE"));
    const { container } = render(<InterviewModal onClose={vi.fn()} />);
    await fillCommon(container);

    submit();

    await waitFor(() => expect(toast).toHaveBeenCalledWith(
      "A dependent service is unavailable. Please try again shortly.", "err"));
  });

  it("filters other attendees by application department and preserves recruiter and hiring manager", async () => {
    const customStaff = [
      { id: 10, name: "Panel One", email: "Panel.One@Example.com", department: "Engineering" },
      { id: 11, name: "Panel Two", email: "panel.two@example.com", department: "QA" },
      { id: 12, name: "Alice Recruiter", email: "alice.recruiter@example.com", department: "Talent Acquisition" },
      { id: 13, name: "Bob Manager", email: "bob.manager@example.com", department: "Leadership" },
    ];
    get.mockImplementation((path) => {
      if (path === "/candidates/search?size=100") {
        return Promise.resolve(wrap({ items: [{ id: 501, name: "Priya S", position: "Annotator" }] }));
      }
      if (path === "/applications/by-candidate/501") {
        return Promise.resolve(wrap([
          {
            id: "app-eng",
            candidateId: 501,
            jobId: "job-eng",
            status: "L1_SCHEDULE",
            duplicate: false,
            recruiter: "Alice Recruiter",
            recruiterUserId: 12,
            hiringManagerUserId: 13,
          },
        ]));
      }
      if (path === "/jobs/job-eng") {
        return Promise.resolve({
          id: "job-eng",
          title: "Backend Engineer",
          department: "Engineering",
          hiringManagerUserId: 13,
        });
      }
      if (path === "/users/attendee-options" || path === "/users/recruiter-options") {
        return Promise.resolve(wrap({ options: customStaff }));
      }
      if (path === "/users/hiring-manager-options") {
        return Promise.resolve(wrap({ options: [] }));
      }
      return Promise.reject(new Error(`unexpected GET ${path}`));
    });

    const { container } = render(<InterviewModal onClose={vi.fn()} />);

    await screen.findByRole("option", { name: "Priya S \u2014 Annotator" });
    type(screen.getByLabelText("Candidate *"), "501");

    await screen.findByRole("option", { name: "Backend Engineer \u2014 L1-SCHEDULE" });
    type(screen.getByLabelText("Application *"), "app-eng");

    // Wait for attendee trigger and pre-selected badges
    await waitFor(() => {
      expect(container.querySelector("#iv-attendees-trigger")).toBeTruthy();
    });

    await waitFor(() => {
      expect(screen.getAllByText("Alice Recruiter").length).toBeGreaterThanOrEqual(1);
      expect(screen.getAllByText("Bob Manager").length).toBeGreaterThanOrEqual(1);
    });

    // Open attendee dropdown
    fireEvent.click(container.querySelector("#iv-attendees-trigger"));

    // Department banner should be displayed
    expect(await screen.findByText(/Department:/i)).toBeInTheDocument();
    expect(screen.getByText("Engineering")).toBeInTheDocument();

    // Panel One (Engineering) should be present
    expect(screen.getByRole("option", { name: /Panel One/i })).toBeInTheDocument();

    // Alice Recruiter & Bob Manager should be present with role badges
    expect(screen.getByRole("option", { name: /Alice Recruiter/i })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: /Bob Manager/i })).toBeInTheDocument();
    expect(screen.getByText("Recruiter")).toBeInTheDocument();
    expect(screen.getByText("Hiring Manager")).toBeInTheDocument();

    // Panel Two (QA) should be excluded because its department is QA, not Engineering
    expect(screen.queryByRole("option", { name: /Panel Two/i })).not.toBeInTheDocument();
  });

  it("allows searching and selecting candidates using the searchable candidate dropdown", async () => {
    const { container } = render(<InterviewModal onClose={vi.fn()} />);

    // Wait for initial candidates to load
    await waitFor(() => {
      expect(container.querySelector("#iv-candidate-trigger")).toBeTruthy();
    });

    const trigger = container.querySelector("#iv-candidate-trigger");
    expect(trigger).toHaveTextContent("Select or search candidate");

    // Open candidate dropdown
    fireEvent.click(trigger);

    // Both candidates appear in the list
    expect(screen.getByText("Priya S")).toBeInTheDocument();
    expect(screen.getByText("Aarav Chopra")).toBeInTheDocument();

    // Type in the search input to filter by "Aarav"
    const searchInput = screen.getByPlaceholderText(/Type candidate name, role, email, skill/i);
    fireEvent.change(searchInput, { target: { value: "Aarav" } });

    // Aarav is visible, Priya is filtered out
    expect(screen.getByText("Aarav Chopra")).toBeInTheDocument();
    expect(screen.queryByText("Priya S")).not.toBeInTheDocument();

    // Click Aarav Chopra to select him
    fireEvent.click(screen.getByText("Aarav Chopra"));

    // Dropdown closes, trigger now displays Aarav Chopra
    expect(screen.queryByPlaceholderText(/Type candidate name, role, email, skill/i)).not.toBeInTheDocument();
    expect(trigger).toHaveTextContent("Aarav Chopra");
    expect(trigger).toHaveTextContent("DevOps Engineer");

    // Clear candidate button resets selection
    const clearBtn = screen.getByTitle("Clear selected candidate");
    fireEvent.click(clearBtn);
    expect(trigger).toHaveTextContent("Select or search candidate");
  });
});
