import { render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { getQueueRoute } from "../lib/constants.js";

const get = vi.fn();
const mockNavigate = vi.fn();
let mockKey = "screening";

vi.mock("../lib/api.js", () => ({ api: { get: (...a) => get(...a) } }));
vi.mock("../state/ModalContext.jsx", () => ({ useModal: () => ({ openModal: vi.fn() }) }));
vi.mock("react-router-dom", () => ({
  useParams: () => ({ key: mockKey }),
  useNavigate: () => mockNavigate,
}));

import QueuePage from "./QueuePage.jsx";

describe("QueuePage — Application Service work queues", () => {
  beforeEach(() => {
    mockKey = "screening";
    mockNavigate.mockReset();
    get.mockReset();
    get.mockResolvedValue({
      data: {
        items: [{
          applicationId: "app-1", candidateId: 101, jobId: "job-1", status: "SCREENING_SELECTED",
          name: "Asha Candidate", position: "Engineer", client: "Acme", recruiter: "Asha",
        }],
        total: 1, page: 1, size: 20, pages: 1,
      },
    });
  });

  it("loads the queue from /applications/queues, not the legacy /candidates/queues", async () => {
    render(<QueuePage />);
    await waitFor(() => expect(get).toHaveBeenCalled());
    expect(get.mock.calls[0][0]).toBe("/applications/queues/screening?page=1&size=20");
    expect(get.mock.calls.some(([url]) => url.startsWith("/candidates/queues"))).toBe(false);
  });

  it("renders the application row with its candidate fields and a readable status", async () => {
    render(<QueuePage />);
    expect(await screen.findByText("Asha Candidate")).toBeInTheDocument();
    expect(screen.getByText("Acme")).toBeInTheDocument();
    expect(screen.queryByText("SCREENING_SELECTED")).not.toBeInTheDocument();
  });

  it("redirects interviews_assigned to /my-interviews", async () => {
    mockKey = "interviews_assigned";
    render(<QueuePage />);
    expect(mockNavigate).toHaveBeenCalledWith("/my-interviews", { replace: true });
    expect(get).not.toHaveBeenCalled();
  });

  it("redirects interview_scheduling to /my-interviews", async () => {
    mockKey = "interview_scheduling";
    render(<QueuePage />);
    expect(mockNavigate).toHaveBeenCalledWith("/my-interviews", { replace: true });
    expect(get).not.toHaveBeenCalled();
  });

  it("redirects feedback_pending to /my-interviews?feedback=pending", async () => {
    mockKey = "feedback_pending";
    render(<QueuePage />);
    expect(mockNavigate).toHaveBeenCalledWith("/my-interviews?feedback=pending", { replace: true });
    expect(get).not.toHaveBeenCalled();
  });

  it("resolves queue routes correctly via getQueueRoute", () => {
    expect(getQueueRoute("interviews_assigned")).toBe("/my-interviews");
    expect(getQueueRoute("interview_scheduling")).toBe("/my-interviews");
    expect(getQueueRoute("feedback_pending")).toBe("/my-interviews?feedback=pending");
    expect(getQueueRoute("screening")).toBe("/queues/screening");
    expect(getQueueRoute("hm_review")).toBe("/queues/hm_review");
  });
});

