import { describe, it, expect, beforeEach } from "vitest";
import {
  NOTIF_TYPE,
  getAllFeedItems,
  getNotificationsForUser,
  recordFeedbackNotification,
  recordOfferDecisionNotification,
  recordRateCardDecisionNotification,
  recordInterviewCancelledNotification,
  recordJdDecisionNotification,
  recordLogisticsSubmittedNotification,
  markAsRead,
  markAllAsRead,
  getUnreadCount,
} from "./notificationStore.js";

beforeEach(() => {
  localStorage.clear();
});

describe("notificationStore", () => {
  it("records and retrieves feedback notifications with proper sender/receiver labeling", () => {
    recordFeedbackNotification({
      senderUserId: "user-1",
      senderName: "Interviewer Dave",
      candidateName: "John Doe",
      candidateId: "cand-1",
      round: "L1 Technical",
      recommendation: "STRONG_HIRE",
      recommendationLabel: "Strong Hire",
      interviewId: "int-1",
    });

    const senderNotifications = getNotificationsForUser("user-1");
    expect(senderNotifications).toHaveLength(1);
    expect(senderNotifications[0].type).toBe(NOTIF_TYPE.FEEDBACK_SENT);
    expect(senderNotifications[0].title).toBe("Feedback Sent");
    expect(senderNotifications[0].targetRoute).toBe("/my-interviews");

    const receiverNotifications = getNotificationsForUser("user-2");
    expect(receiverNotifications).toHaveLength(1);
    expect(receiverNotifications[0].type).toBe(NOTIF_TYPE.FEEDBACK_RECEIVED);
    expect(receiverNotifications[0].title).toBe("Feedback Received");
    expect(receiverNotifications[0].message).toContain("Scorecard received from Interviewer Dave");
  });

  it("records offer decisions (ACCEPT and DECLINE)", () => {
    recordOfferDecisionNotification({
      candidateName: "Alice Smith",
      candidateId: "cand-2",
      decision: "ACCEPT",
      jobTitle: "Senior Java Engineer",
    });

    recordOfferDecisionNotification({
      candidateName: "Bob Brown",
      candidateId: "cand-3",
      decision: "DECLINE",
      jobTitle: "DevOps Engineer",
      comments: "Accepted another role",
    });

    const list = getNotificationsForUser("recruiter-1");
    expect(list).toHaveLength(2);

    const [declined, accepted] = list;
    expect(declined.type).toBe(NOTIF_TYPE.OFFER_DECLINED);
    expect(declined.title).toBe("Job Offer Declined");
    expect(declined.message).toContain("Bob Brown");
    expect(declined.message).toContain("Accepted another role");
    expect(declined.targetRoute).toBe("/candidates");

    expect(accepted.type).toBe(NOTIF_TYPE.OFFER_ACCEPTED);
    expect(accepted.title).toBe("Job Offer Accepted");
    expect(accepted.message).toContain("Alice Smith");
    expect(accepted.targetRoute).toBe("/candidates");
  });

  it("records rate card decisions (ACCEPT and REQUEST_REVISION)", () => {
    recordRateCardDecisionNotification({
      candidateName: "Carlos Dev",
      candidateId: "cand-4",
      decision: "ACCEPT",
      role: "Freelance React Architect",
    });

    recordRateCardDecisionNotification({
      candidateName: "Diana Architect",
      candidateId: "cand-5",
      decision: "REQUEST_REVISION",
      role: "Freelance Cloud Consultant",
      comments: "Requesting hourly rate adjustment",
    });

    const list = getNotificationsForUser("recruiter-1");
    expect(list).toHaveLength(2);

    const [revision, accepted] = list;
    expect(revision.type).toBe(NOTIF_TYPE.RATE_CARD_REVISION);
    expect(revision.title).toBe("Rate Card Revision Requested");
    expect(revision.message).toContain("Diana Architect");
    expect(revision.targetRoute).toBe("/rate-cards");

    expect(accepted.type).toBe(NOTIF_TYPE.RATE_CARD_ACCEPTED);
    expect(accepted.title).toBe("Rate Card Accepted");
    expect(accepted.message).toContain("Carlos Dev");
    expect(accepted.targetRoute).toBe("/rate-cards");
  });

  it("records interview cancellations", () => {
    recordInterviewCancelledNotification({
      candidateName: "Evan Peters",
      candidateId: "cand-6",
      round: "L2 Deep Dive",
      reason: "Panel unavailable due to production deployment",
    });

    const list = getNotificationsForUser("recruiter-1");
    expect(list).toHaveLength(1);
    expect(list[0].type).toBe(NOTIF_TYPE.INTERVIEW_CANCELLED);
    expect(list[0].title).toBe("Interview Cancelled");
    expect(list[0].message).toContain("Panel unavailable due to production deployment");
    expect(list[0].targetRoute).toBe("/my-interviews");
  });

  it("records candidate JD specification reviews (CONFIRM and DECLINE)", () => {
    recordJdDecisionNotification({
      candidateName: "Fiona Gallagher",
      candidateId: "cand-7",
      confirmed: true,
      jobTitle: "Fullstack Engineer",
    });

    recordJdDecisionNotification({
      candidateName: "George Miller",
      candidateId: "cand-8",
      confirmed: false,
      jobTitle: "Data Scientist",
      comments: "Role shift timings not aligning",
    });

    const list = getNotificationsForUser("recruiter-1");
    expect(list).toHaveLength(2);

    const [declined, confirmed] = list;
    expect(declined.type).toBe(NOTIF_TYPE.JD_DECLINED);
    expect(declined.title).toBe("Job Specs Declined");
    expect(declined.message).toContain("Role shift timings not aligning");
    expect(declined.targetRoute).toBe("/candidates");

    expect(confirmed.type).toBe(NOTIF_TYPE.JD_CONFIRMED);
    expect(confirmed.title).toBe("Job Specs Confirmed");
    expect(confirmed.message).toContain("Fiona Gallagher");
    expect(confirmed.targetRoute).toBe("/candidates");
  });

  it("records candidate onboarding logistics submissions", () => {
    recordLogisticsSubmittedNotification({
      candidateName: "Hannah Abbott",
      candidateId: "cand-9",
      jobTitle: "Frontend Architect",
    });

    const list = getNotificationsForUser("recruiter-1");
    expect(list).toHaveLength(1);
    expect(list[0].type).toBe(NOTIF_TYPE.LOGISTICS_SUBMITTED);
    expect(list[0].title).toBe("Logistics Details Submitted");
    expect(list[0].message).toContain("Hannah Abbott");
    expect(list[0].message).toContain("Frontend Architect");
    expect(list[0].targetRoute).toBe("/candidates");
  });

  it("handles read status marking and unread counting", () => {
    const item1 = recordLogisticsSubmittedNotification({
      candidateName: "User One",
      candidateId: "c1",
      jobTitle: "Role 1",
    });
    const item2 = recordJdDecisionNotification({
      candidateName: "User Two",
      candidateId: "c2",
      confirmed: true,
      jobTitle: "Role 2",
    });

    expect(getUnreadCount("u-100")).toBe(2);

    markAsRead("u-100", item1.id);
    expect(getUnreadCount("u-100")).toBe(1);

    markAllAsRead("u-100");
    expect(getUnreadCount("u-100")).toBe(0);
  });
});

