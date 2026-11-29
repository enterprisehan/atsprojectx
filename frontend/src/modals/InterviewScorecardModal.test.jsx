import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
const put = vi.fn();
const toast = vi.fn();

vi.mock("../lib/api.js", async (orig) => ({
  ...(await orig()),
  api: {
    get: (...a) => get(...a),
    post: (...a) => post(...a),
    put: (...a) => put(...a),
  },
}));

vi.mock("../state/ToastContext.jsx", () => ({ useToast: () => toast }));

import { ApiError } from "../lib/api.js";
import InterviewScorecardModal from "./InterviewScorecardModal.jsx";

const wrap = (data) => ({ status: "success", message: null, data });

const IV = {
  id: "iv-101",
  subject: "Backend Engineer — L1",
  round: "L1 Interview",
  applicationId: "app-101",
  candidateId: 501,
};

beforeEach(() => {
  get.mockReset();
  post.mockReset();
  put.mockReset();
  toast.mockReset();
});

describe("InterviewScorecardModal", () => {
  it("renders the empty form and validates required ratings and recommendation", async () => {
    get.mockRejectedValue(new ApiError("Not found", 404, undefined, "FEEDBACK_NOT_FOUND"));

    const onClose = vi.fn();
    render(<InterviewScorecardModal interview={IV} onClose={onClose} />);

    await waitFor(() => {
      expect(screen.getByText("Technical Skills *")).toBeInTheDocument();
    });

    expect(screen.getByText("Domain Knowledge *")).toBeInTheDocument();
    expect(screen.getByText("Communication *")).toBeInTheDocument();
    expect(screen.getByText("Hiring Recommendation *")).toBeInTheDocument();

    // Click Submit without selecting ratings or recommendation
    fireEvent.click(screen.getByRole("button", { name: "Submit Scorecard" }));

    // Validation error shown
    expect(screen.getByText("Please provide a Technical Skills rating from 1 to 5.")).toBeInTheDocument();
    expect(post).not.toHaveBeenCalled();
  });

  it("submits valid scorecard successfully and emits events", async () => {
    get.mockRejectedValue(new ApiError("Not found", 404, undefined, "FEEDBACK_NOT_FOUND"));
    post.mockResolvedValue(wrap({ id: "fb-1", statusSynchronized: true }));

    const onClose = vi.fn();
    render(<InterviewScorecardModal interview={IV} onClose={onClose} />);

    await waitFor(() => {
      expect(screen.getByText("Technical Skills *")).toBeInTheDocument();
    });

    // Select ratings: Technical 5, Domain 4, Communication 4
    // Each rating row has buttons 1, 2, 3, 4, 5
    const buttons5 = screen.getAllByRole("button", { name: "5" });
    fireEvent.click(buttons5[0]); // Technical 5

    const buttons4 = screen.getAllByRole("button", { name: "4" });
    fireEvent.click(buttons4[1]); // Domain 4
    fireEvent.click(buttons4[2]); // Communication 4

    // Select Hiring Recommendation: "Strong Hire"
    fireEvent.click(screen.getByRole("button", { name: "Strong Hire" }));

    // Fill in strengths, weaknesses, comments
    const textareas = screen.getAllByRole("textbox");
    fireEvent.change(textareas[0], { target: { value: "Excellent Java knowledge" } });
    fireEvent.change(textareas[1], { target: { value: "None" } });
    fireEvent.change(textareas[2], { target: { value: "Strong hire for L1" } });

    // Submit
    fireEvent.click(screen.getByRole("button", { name: "Submit Scorecard" }));

    await waitFor(() => {
      expect(post).toHaveBeenCalledWith("/interviews/iv-101/feedback", {
        technicalRating: 5,
        domainRating: 4,
        communicationRating: 4,
        recommendation: "STRONG_HIRE",
        strengths: "Excellent Java knowledge",
        weaknesses: "None",
        comments: "Strong hire for L1",
      });
    });

    expect(toast).toHaveBeenCalledWith("Scorecard submitted successfully");
    expect(onClose).toHaveBeenCalled();
  });

  it("displays retrieved feedback and allows updating it", async () => {
    const existingFeedback = {
      id: "fb-1",
      interviewId: "iv-101",
      technicalRating: 4,
      domainRating: 4,
      communicationRating: 3,
      recommendation: "HIRE",
      strengths: "Previous strengths",
      weaknesses: "Previous weaknesses",
      comments: "Previous comments",
    };
    get.mockResolvedValue(wrap(existingFeedback));
    put.mockResolvedValue(wrap({ ...existingFeedback, technicalRating: 5 }));

    const onClose = vi.fn();
    render(<InterviewScorecardModal interview={IV} onClose={onClose} />);

    await waitFor(() => {
      expect(screen.getByText("Previously Saved")).toBeInTheDocument();
    });

    expect(screen.getByRole("button", { name: "Update Scorecard" })).toBeInTheDocument();

    // Change technical rating from 4 to 5
    const buttons5 = screen.getAllByRole("button", { name: "5" });
    fireEvent.click(buttons5[0]); // Technical 5

    // Submit update
    fireEvent.click(screen.getByRole("button", { name: "Update Scorecard" }));

    await waitFor(() => {
      expect(put).toHaveBeenCalledWith(
        "/interviews/iv-101/feedback",
        expect.objectContaining({
          technicalRating: 5,
          domainRating: 4,
          communicationRating: 3,
          recommendation: "HIRE",
        })
      );
    });

    expect(toast).toHaveBeenCalledWith("Scorecard updated successfully");
    expect(onClose).toHaveBeenCalled();
  });

  it("displays backend validation errors without falsely indicating success", async () => {
    get.mockRejectedValue(new ApiError("Not found", 404, undefined, "FEEDBACK_NOT_FOUND"));
    post.mockRejectedValue(
      new ApiError("Validation failed", 400, undefined, "VALIDATION_FAILED", [
        "technicalRating must be between 1 and 5",
      ])
    );

    render(<InterviewScorecardModal interview={IV} onClose={vi.fn()} />);

    await waitFor(() => {
      expect(screen.getByText("Technical Skills *")).toBeInTheDocument();
    });

    // Select ratings and recommendation
    const buttons5 = screen.getAllByRole("button", { name: "5" });
    fireEvent.click(buttons5[0]);
    fireEvent.click(buttons5[1]);
    fireEvent.click(buttons5[2]);
    fireEvent.click(screen.getByRole("button", { name: "Hire" }));

    fireEvent.click(screen.getByRole("button", { name: "Submit Scorecard" }));

    await waitFor(() => {
      expect(screen.getByText("technicalRating must be between 1 and 5")).toBeInTheDocument();
    });

    expect(toast).toHaveBeenCalledWith("technicalRating must be between 1 and 5", "err");
  });

  it("displays permission-related errors correctly", async () => {
    get.mockRejectedValue(new ApiError("Not found", 404, undefined, "FEEDBACK_NOT_FOUND"));
    post.mockRejectedValue(
      new ApiError("You do not have permission to perform this action.", 403, undefined, "PERMISSION_DENIED")
    );

    render(<InterviewScorecardModal interview={IV} onClose={vi.fn()} />);

    await waitFor(() => {
      expect(screen.getByText("Technical Skills *")).toBeInTheDocument();
    });

    const buttons4 = screen.getAllByRole("button", { name: "4" });
    fireEvent.click(buttons4[0]);
    fireEvent.click(buttons4[1]);
    fireEvent.click(buttons4[2]);
    fireEvent.click(screen.getByRole("button", { name: "Hire" }));

    fireEvent.click(screen.getByRole("button", { name: "Submit Scorecard" }));

    await waitFor(() => {
      expect(screen.getByText("You do not have permission to perform this action.")).toBeInTheDocument();
    });

    expect(toast).toHaveBeenCalledWith("You do not have permission to perform this action.", "err");
  });
});
