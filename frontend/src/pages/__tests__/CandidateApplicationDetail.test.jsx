import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import CandidateApplicationDetail from "../CandidateApplicationDetail.jsx";
import { api } from "../../lib/api.js";
import * as offerApi from "../../lib/offerApi.js";
import * as interviewApi from "../../lib/interviewApi.js";
import * as rateCardApi from "../../lib/rateCardApi.js";

const mockLogout = vi.fn();

vi.mock("../../state/AuthContext.jsx", () => ({
  useAuth: () => ({
    user: {
      name: "Akash",
      username: "akash@example.com",
      email: "akash@example.com",
      userType: "CANDIDATE",
      role: "CANDIDATE",
    },
    logout: mockLogout,
  }),
}));

vi.mock("../../lib/offerApi.js", async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    getMyOfferForApplication: vi.fn(),
    getMyOffersForApplication: vi.fn(),
    respondToMyOffer: vi.fn(),
  };
});

vi.mock("../../lib/interviewApi.js", async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    getMyInterviewsForApplication: vi.fn(),
  };
});

vi.mock("../../lib/rateCardApi.js", async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    getMyRateCardsForApplication: vi.fn().mockResolvedValue([]),
    respondToMyRateCard: vi.fn(),
  };
});

const mockApplication = {
  id: "app-uuid-1",
  candidateId: 101,
  candidateName: "Akash",
  jobId: "job-uuid-1",
  jobTitle: "Network Engineer L-5",
  status: "JD_SHARED",
  location: "Bangalore (Hybrid)",
  experience: "5-8 years",
  budget: "20-25 LPA",
  shift: "General Shift",
  skills: "Routing, Switching, BGP, OSPF",
  description: "Responsible for managing enterprise core networks.",
  createdAt: "2026-10-06T10:00:00Z",
  updatedAt: "2026-10-07T10:00:00Z",
  awaitingConfirmation: true,
};

const mockOffer = {
  id: "offer-uuid-101",
  applicationId: "app-uuid-1",
  candidateId: 101,
  candidateName: "Akash",
  jobId: "job-uuid-1",
  jobTitle: "Network Engineer L-5",
  salary: "9999999",
  currency: "INR",
  employmentType: "FULL_TIME",
  status: "PENDING",
  // Far future: a pending offer must stay valid whatever day the suite runs.
  expiresAt: "2099-10-19T18:00:00Z",
  createdAt: "2026-10-07T15:55:00Z",
};

function renderDetail(appId = "app-uuid-1") {
  return render(
    <MemoryRouter initialEntries={[`/candidate/applications/${appId}`]}>
      <Routes>
        <Route path="/candidate/applications/:id" element={<CandidateApplicationDetail />} />
        <Route path="/candidate/dashboard" element={<div>Candidate Dashboard Page</div>} />
      </Routes>
    </MemoryRouter>
  );
}

describe("CandidateApplicationDetail Page", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
    vi.mocked(offerApi.getMyOfferForApplication).mockResolvedValue(null);
    vi.mocked(offerApi.getMyOffersForApplication).mockResolvedValue([]);
    vi.mocked(interviewApi.getMyInterviewsForApplication).mockResolvedValue([]);
  });

  it("renders role specifications and review checklist when loaded", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: mockApplication,
    });

    renderDetail();

    expect(await screen.findByText("Network Engineer L-5")).toBeInTheDocument();
    expect(screen.getByText("Bangalore (Hybrid)")).toBeInTheDocument();
    expect(screen.getByText("5-8 years")).toBeInTheDocument();
    expect(screen.getByText("General Shift")).toBeInTheDocument();
    expect(screen.getByText("Routing")).toBeInTheDocument();
    expect(screen.getByText("Responsible for managing enterprise core networks.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Confirm & Accept Role/i })).toBeInTheDocument();
  });

  it("shows no compensation row: the internal budget is confidential and no placeholder stands in for it", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: mockApplication,
    });

    renderDetail();

    expect(await screen.findByText("Bangalore (Hybrid)")).toBeInTheDocument();
    // Even a budget value that reaches the page is not rendered.
    expect(screen.queryByText("20-25 LPA")).not.toBeInTheDocument();
    expect(screen.queryByText(/Competitive Standard/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Annual Compensation/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Compensation range allocated/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/compensation budget/i)).not.toBeInTheDocument();
  });

  it("handles successful agreement submission", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: mockApplication,
    });
    const postSpy = vi.spyOn(api, "post").mockResolvedValue({
      status: "success",
      data: { success: true },
    });

    renderDetail();

    const confirmBtn = await screen.findByRole("button", { name: /Confirm & Accept Role/i });
    await userEvent.click(confirmBtn);

    await waitFor(() => {
      expect(postSpy).toHaveBeenCalledWith(
        "/applications/my-applications/app-uuid-1/jd-confirmation",
        { agree: true, comments: undefined }
      );
    });
  });

  it("handles role decline flow with feedback comments", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: mockApplication,
    });
    const postSpy = vi.spyOn(api, "post").mockResolvedValue({
      status: "success",
      data: { success: true },
    });

    renderDetail();

    const declineBtn = await screen.findByRole("button", { name: /Decline Role/i });
    await userEvent.click(declineBtn);

    const textarea = screen.getByPlaceholderText(/Let us know why you are declining/i);
    await userEvent.type(textarea, "Location is too far");

    const submitDeclineBtn = screen.getByRole("button", { name: /Confirm Decline/i });
    await userEvent.click(submitDeclineBtn);

    await waitFor(() => {
      expect(postSpy).toHaveBeenCalledWith(
        "/applications/my-applications/app-uuid-1/jd-confirmation",
        { agree: false, comments: "Location is too far" }
      );
    });
  });

  it("renders official offer letter card and handles offer acceptance", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: { ...mockApplication, status: "OFFER_EXTENDED" },
    });
    vi.mocked(offerApi.getMyOffersForApplication).mockResolvedValue([mockOffer]);
    vi.mocked(offerApi.respondToMyOffer).mockResolvedValue({ success: true, status: "ACCEPTED" });

    renderDetail();

    expect(await screen.findByText("Official Job Offer Letter")).toBeInTheDocument();
    expect(screen.getByText("₹99,99,999")).toBeInTheDocument();
    expect(screen.getByText("FULL TIME")).toBeInTheDocument();

    const acceptOfferBtn = screen.getByRole("button", { name: /Accept Offer/i });
    await userEvent.click(acceptOfferBtn);

    await waitFor(() => {
      expect(offerApi.respondToMyOffer).toHaveBeenCalledWith("app-uuid-1", "ACCEPT", "");
    });
  });

  it("handles offer decline flow with feedback comments", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: { ...mockApplication, status: "OFFER_EXTENDED" },
    });
    vi.mocked(offerApi.getMyOffersForApplication).mockResolvedValue([mockOffer]);
    vi.mocked(offerApi.respondToMyOffer).mockResolvedValue({ success: true, status: "DECLINED" });

    renderDetail();

    expect(await screen.findByText("Official Job Offer Letter")).toBeInTheDocument();

    const declineOfferBtn = screen.getByRole("button", { name: /Decline Offer/i });
    await userEvent.click(declineOfferBtn);

    const textarea = screen.getByPlaceholderText(/Accepted another offer, compensation mismatch/i);
    await userEvent.type(textarea, "Found another opportunity closer to home");

    const submitDeclineBtn = screen.getByRole("button", { name: /Confirm Decline Offer/i });
    await userEvent.click(submitDeclineBtn);

    await waitFor(() => {
      expect(offerApi.respondToMyOffer).toHaveBeenCalledWith(
        "app-uuid-1",
        "DECLINE",
        "Found another opportunity closer to home"
      );
    });
  });

  it("renders expired offer banner and disables accept/decline actions when offer is past expiry", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: { ...mockApplication, status: "OFFER_EXTENDED" },
    });
    vi.mocked(offerApi.getMyOffersForApplication).mockResolvedValue([
      {
        ...mockOffer,
        expiresAt: "2020-01-01T10:00:00Z", // Past date
      },
    ]);

    renderDetail();

    expect(await screen.findByText("Official Job Offer Letter")).toBeInTheDocument();
    expect(screen.getByText("EXPIRED")).toBeInTheDocument();
    expect(screen.getByText("Offer Validity Expired")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Accept Offer/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Decline Offer/i })).not.toBeInTheDocument();
  });

  it("renders all offers in chronological order (latest at top, oldest at bottom) with statuses", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: { ...mockApplication, status: "OFFER_EXTENDED" },
    });

    const multipleOffers = [
      {
        id: "offer-uuid-old",
        applicationId: "app-uuid-1",
        candidateId: 101,
        jobId: "job-uuid-1",
        salary: "1500000",
        currency: "INR",
        employmentType: "FULL_TIME",
        status: "DECLINED",
        candidateComments: "Expectations not met",
        expiresAt: "2026-10-10T18:00:00Z",
        createdAt: "2026-10-01T10:00:00Z",
      },
      {
        id: "offer-uuid-latest",
        applicationId: "app-uuid-1",
        candidateId: 101,
        jobId: "job-uuid-1",
        salary: "1800000",
        currency: "INR",
        employmentType: "FULL_TIME",
        status: "PENDING",
        expiresAt: "2099-10-25T18:00:00Z",
        createdAt: "2026-10-07T12:00:00Z",
      },
    ];

    vi.mocked(offerApi.getMyOffersForApplication).mockResolvedValue(multipleOffers);

    renderDetail();

    expect(await screen.findByText("Offer History & Extended Letters")).toBeInTheDocument();
    expect(screen.getByText(/2 total offers extended/i)).toBeInTheDocument();
    expect(screen.getByText("Latest Offer")).toBeInTheDocument();
    expect(screen.getByText("Offer #1 (Superseded)")).toBeInTheDocument();
    expect(screen.getByText("₹18,00,000")).toBeInTheDocument();
    expect(screen.getByText("₹15,00,000")).toBeInTheDocument();
    expect(screen.getByText("Offer Declined")).toBeInTheDocument();
    expect(screen.getByText(/Expectations not met/i)).toBeInTheDocument();
  });

  it("allows switching between reached stages while keeping future stages locked and disabled", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        status: "SHORTLISTED",
        awaitingConfirmation: false,
      },
    });

    renderDetail();

    expect(await screen.findByText("Hiring Journey & Round Progression")).toBeInTheDocument();

    // Stage 1 (JD Review) is completed and clickable
    const jdBtn = screen.getByRole("button", { name: /JD Review/i });
    expect(jdBtn).not.toBeDisabled();

    // Stage 2 (Screening) is active and clickable
    const screeningBtn = screen.getByRole("button", { name: /Screening/i });
    expect(screeningBtn).not.toBeDisabled();

    // Future stages (Interviews, Final Review, Job Offer) are locked and disabled
    const interviewsBtn = screen.getByRole("button", { name: /Interviews/i });
    expect(interviewsBtn).toBeDisabled();

    const finalReviewBtn = screen.getByRole("button", { name: /Final Review/i });
    expect(finalReviewBtn).toBeDisabled();

    const offerBtn = screen.getByRole("button", { name: /Job Offer/i });
    expect(offerBtn).toBeDisabled();

    // Clicking active stage 2 switches to Screening view
    await userEvent.click(screeningBtn);
    expect(await screen.findByText("Screening & Profile Verification")).toBeInTheDocument();

    // Clicking back to past stage 1 switches to JD Review view
    await userEvent.click(jdBtn);
    expect(await screen.findByText("Role Specifications")).toBeInTheDocument();
  });

  it("renders Stage 2 with Not Selected status when candidate is rejected in screening round", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        status: "NOT_SELECTED",
        statusLabel: "Not Selected",
        awaitingConfirmation: false,
      },
    });

    renderDetail();

    expect(await screen.findByText("Hiring Journey & Round Progression")).toBeInTheDocument();

    // Stage 1 (JD Review) should be cleared and clickable
    const jdBtn = screen.getByRole("button", { name: /JD Review/i });
    expect(jdBtn).not.toBeDisabled();
    expect(screen.getByText(/Cleared/i)).toBeInTheDocument();

    // Stage 2 (Screening) should be current/active with Not Selected badge
    const screeningBtn = screen.getByRole("button", { name: /Screening/i });
    expect(screeningBtn).not.toBeDisabled();

    // Screening page details should be active
    expect(await screen.findByText("Screening & Profile Verification")).toBeInTheDocument();
    expect(screen.getByText("Application Update: Screening Concluded")).toBeInTheDocument();

    // Future stages should be disabled/locked
    expect(screen.getByRole("button", { name: /Interviews/i })).toBeDisabled();
    expect(screen.getByRole("button", { name: /Final Review/i })).toBeDisabled();
    expect(screen.getByRole("button", { name: /Job Offer/i })).toBeDisabled();
  });

  it("renders scheduled interview cards with meeting links and instructions in Stage 3", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        status: "INTERVIEW_SCHEDULED",
        statusLabel: "Interview Scheduled",
        awaitingConfirmation: false,
      },
    });

    const mockScheduledInterviews = [
      {
        id: "iv-uuid-1",
        applicationId: "app-uuid-1",
        candidateId: 101,
        jobId: "job-uuid-1",
        subject: "L1 Technical Assessment",
        round: "L1 Interview",
        mode: "ONLINE",
        scheduledAt: "2026-10-15T15:00:00+05:30",
        endAt: "2026-10-15T16:00:00+05:30",
        joinUrl: "https://meet.google.com/abc-defg-hij",
        instructions: "Please prepare a working IDE and test your microphone and webcam.",
        status: "SCHEDULED",
      },
    ];

    vi.mocked(interviewApi.getMyInterviewsForApplication).mockResolvedValue(mockScheduledInterviews);

    renderDetail();

    expect(await screen.findByText("Hiring Journey & Round Progression")).toBeInTheDocument();

    // Stage 3 (Interviews) should be active and selected
    expect(await screen.findByText("L1 Technical Assessment")).toBeInTheDocument();
    expect(screen.getByText("L1 Interview")).toBeInTheDocument();
    expect(screen.getByText(/Online Video Call/i)).toBeInTheDocument();
    expect(screen.getByText("Join Meeting")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Join Meeting/i })).toHaveAttribute(
      "href",
      "https://meet.google.com/abc-defg-hij"
    );
    expect(screen.getByText(/Please prepare a working IDE/i)).toBeInTheDocument();
  });

  it("renders scheduled HR / managerial interview cards with meeting links directly in Stage 4 (Final Review)", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        status: "FINAL_REVIEW",
        statusLabel: "Final Review",
        awaitingConfirmation: false,
      },
    });

    const mockHrInterviews = [
      {
        id: "iv-uuid-hr",
        applicationId: "app-uuid-1",
        candidateId: 101,
        jobId: "job-uuid-1",
        subject: "Leadership & Culture Fitment",
        round: "HR",
        mode: "ONLINE",
        scheduledAt: "2026-10-18T16:00:00+05:30",
        endAt: "2026-10-18T17:00:00+05:30",
        joinUrl: "https://teams.microsoft.com/l/meetup-join/12345",
        instructions: "Prepare salary expectations and questions for the HR Director.",
        status: "SCHEDULED",
      },
    ];

    vi.mocked(interviewApi.getMyInterviewsForApplication).mockResolvedValue(mockHrInterviews);

    renderDetail();

    expect(await screen.findByText("Hiring Journey & Round Progression")).toBeInTheDocument();

    // Stage 4 should be active and display the HR interview card
    expect(await screen.findByText("Leadership & Culture Fitment")).toBeInTheDocument();
    expect(screen.getByText("HR")).toBeInTheDocument();
    expect(screen.getByText("Leadership & Managerial Review")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Join Meeting/i })).toHaveAttribute(
      "href",
      "https://teams.microsoft.com/l/meetup-join/12345"
    );
  });

  it("strictly separates technical interviews into Stage 3 and HR/Managerial interviews into Stage 4", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        status: "FINAL_REVIEW",
        statusLabel: "Final Review",
        awaitingConfirmation: false,
      },
    });

    const mixedInterviews = [
      {
        id: "iv-tech-1",
        applicationId: "app-uuid-1",
        candidateId: 101,
        jobId: "job-uuid-1",
        subject: "L1 Coding Assessment",
        round: "L1 Interview",
        mode: "ONLINE",
        scheduledAt: "2026-10-15T15:00:00+05:30",
        endAt: "2026-10-15T16:00:00+05:30",
        joinUrl: "https://meet.google.com/tech-l1-call",
        status: "SCHEDULED",
      },
      {
        id: "iv-managerial-1",
        applicationId: "app-uuid-1",
        candidateId: 101,
        jobId: "job-uuid-1",
        subject: "Engineering Manager Fitment",
        round: "Managerial",
        mode: "ONLINE",
        scheduledAt: "2026-10-18T16:00:00+05:30",
        endAt: "2026-10-18T17:00:00+05:30",
        joinUrl: "https://teams.microsoft.com/manager-call",
        status: "SCHEDULED",
      },
    ];

    vi.mocked(interviewApi.getMyInterviewsForApplication).mockResolvedValue(mixedInterviews);

    renderDetail();

    // In Stage 4 (Final Review): Only Managerial interview must appear
    expect(await screen.findByText("Engineering Manager Fitment")).toBeInTheDocument();
    expect(screen.getByText("Managerial")).toBeInTheDocument();
    expect(screen.queryByText("L1 Coding Assessment")).not.toBeInTheDocument();

    // Click on Stage 3 (Interviews button): Only L1 interview must appear
    const stage3Button = screen.getByRole("button", { name: /Interviews/i });
    await userEvent.click(stage3Button);

    expect(await screen.findByText("L1 Coding Assessment")).toBeInTheDocument();
    expect(screen.queryByText("Engineering Manager Fitment")).not.toBeInTheDocument();
  });

  it("renders Stage 6 (Confirmed & Selected) with congratulations, email check, and NDA onboarding instructions when status is SELECTED", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        status: "SELECTED",
        statusLabel: "Selected",
        awaitingConfirmation: false,
      },
    });

    renderDetail();

    expect(await screen.findByText(/Congratulations, Akash!/i)).toBeInTheDocument();
    expect(screen.getByText(/Please Check Your Email Inbox for Official Paperwork/i)).toBeInTheDocument();
    expect(screen.getAllByText(/Non-Disclosure Agreement \(NDA\)/i).length).toBeGreaterThan(0);
    expect(screen.getByText("Sign Non-Disclosure Agreement (NDA)")).toBeInTheDocument();
    expect(screen.getByText("Review & E-Sign Offer Letter")).toBeInTheDocument();
    expect(screen.getByText("KYC & Document Verification")).toBeInTheDocument();
    expect(screen.getByText("Stage 6 of 6 Active")).toBeInTheDocument();
  });

  it("renders Stage 5 with Freelancer Rate Card terms and drafting status instead of 'Offer Round Not Yet Reached'", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        employmentType: "FREELANCER",
        status: "SELECTED",
        statusLabel: "Selected",
      },
    });

    vi.mocked(rateCardApi.getMyRateCardsForApplication).mockResolvedValue([
      {
        id: "rc-uuid-1",
        role: "Contract QA Automation",
        billingType: "HOURLY",
        currency: "INR",
        rate: 250,
        status: "DRAFT",
        version: 1,
        maxHours: 40,
        startDate: "2026-12-01",
      },
    ]);

    renderDetail();

    // Stage 5 should be titled Rate Card
    const stage5Button = await screen.findByRole("button", { name: /Rate Card/i });
    expect(stage5Button).toBeInTheDocument();
    await userEvent.click(stage5Button);

    // Should display rate card terms, not the locked card
    expect(await screen.findByText("Consulting Rate Card & Commercial Terms")).toBeInTheDocument();
    expect(screen.getByText("Drafting Terms")).toBeInTheDocument();
    expect(screen.getByText("Contract QA Automation")).toBeInTheDocument();
    expect(screen.getByText("HOURLY")).toBeInTheDocument();
    expect(screen.getByText(/250/)).toBeInTheDocument();
    expect(screen.getByText(/40 hrs \/ week/i)).toBeInTheDocument();
    expect(screen.getByText(/Drafting in Progress/i)).toBeInTheDocument();
    expect(screen.queryByText("Offer Round Not Yet Reached")).not.toBeInTheDocument();
  });

  it("allows candidate to accept a SENT rate card from Candidate Portal", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        employmentType: "FREELANCER",
        status: "SELECTED",
      },
    });

    vi.mocked(rateCardApi.getMyRateCardsForApplication).mockResolvedValue([
      {
        id: "rc-uuid-2",
        role: "Freelance Senior Dev",
        billingType: "HOURLY",
        currency: "INR",
        rate: 500,
        status: "SENT",
        version: 1,
      },
    ]);

    vi.mocked(rateCardApi.respondToMyRateCard).mockResolvedValue({
      id: "rc-uuid-2",
      status: "ACCEPTED",
    });

    renderDetail();

    const stage5Button = await screen.findByRole("button", { name: /Rate Card/i });
    await userEvent.click(stage5Button);

    const acceptBtn = await screen.findByRole("button", { name: /Accept Commercial Terms & Rate Card/i });
    expect(acceptBtn).toBeInTheDocument();
    await userEvent.click(acceptBtn);

    await waitFor(() => {
      expect(rateCardApi.respondToMyRateCard).toHaveBeenCalledWith("app-uuid-1", "ACCEPT", "");
    });
  });

  it("does not expose internal scorecards or panelist evaluation feedback to candidates", async () => {
    vi.spyOn(api, "get").mockResolvedValue({
      status: "success",
      data: {
        ...mockApplication,
        status: "SELECTED",
      },
    });

    vi.mocked(interviewApi.getMyInterviewsForApplication).mockResolvedValue([
      {
        id: "iv-1",
        subject: "L1 Technical Round",
        round: "Technical L1",
        mode: "ONLINE",
        scheduledAt: "2026-11-20T10:00:00Z",
        endAt: "2026-11-20T11:00:00Z",
        status: "SCHEDULED",
        joinUrl: "https://meet.google.com/abc-defg-hij",
      },
    ]);

    renderDetail();

    // Verify candidate sees their scheduled interview and guidelines
    const stage3Button = await screen.findByRole("button", { name: /Interviews/i });
    await userEvent.click(stage3Button);

    expect(await screen.findByText("L1 Technical Round")).toBeInTheDocument();
    expect(screen.getByText("Technical Preparation Guidelines")).toBeInTheDocument();

    // Verify internal scorecard and evaluator ratings are strictly hidden from candidates
    expect(screen.queryByText(/Technical Evaluation Assessment Scorecard/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Screening & Profile Compatibility Scorecard/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Leadership & Cultural Fitment Evaluation Scorecard/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Top 5% Percentile/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Strong Hire/i)).not.toBeInTheDocument();
  });
});
