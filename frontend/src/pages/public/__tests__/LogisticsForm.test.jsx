import React from "react";
import { describe, it, expect, vi, beforeEach } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Routes, Route } from "react-router-dom";
import LogisticsForm from "../LogisticsForm.jsx";
import * as candidateApi from "../../../lib/candidateApi.js";
import { api, ApiError } from "../../../lib/api.js";

function renderAt(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/apply/logistics" element={<LogisticsForm />} />
      </Routes>
    </MemoryRouter>
  );
}

// Application Service's LogisticsResponse, exactly as LogisticsController
// returns it: a bare body (no { status, data } envelope), camelCase fields,
// and the stored submission as a JSON string.
const PENDING = {
  applicationId: "5b0f7f8e-0000-4000-8000-000000000001",
  candidateName: "Asha",
  jobTitle: "Engineer",
  alreadySubmitted: false,
  logistics: null,
  logisticsSubmittedAt: null,
  status: "SCREENING_SELECTED",
};

// PublicActionResponse from POST /application-logistics/{token}.
const SUBMITTED_ACK = { applicationId: PENDING.applicationId, status: "JD_SHARED", message: "Logistics submitted" };

const SNAKE_KEYS = [
  "has_laptop", "engagement_type", "availability_hours_per_week", "work_mode",
  "connectivity_confirmed", "wifi_bandwidth_mbps", "power_backup_available",
  "dedicated_workspace", "laptop_ram_gb", "laptop_os",
];

beforeEach(() => {
  vi.restoreAllMocks();
});

describe("LogisticsForm", () => {
  it("shows a loading state before the token resolves", () => {
    vi.spyOn(candidateApi, "getLogistics").mockReturnValue(new Promise(() => {}));
    renderAt("/apply/logistics?token=abc");
    expect(document.querySelector(".animate-pulse")).toBeTruthy();
  });

  it("renders the form from the bare camelCase LogisticsResponse", async () => {
    vi.spyOn(candidateApi, "getLogistics").mockResolvedValue(PENDING);
    renderAt("/apply/logistics?token=abc");

    expect(await screen.findByText(/A few quick details/i)).toBeInTheDocument();
    expect(screen.getByText(/Hi Asha/)).toBeInTheDocument();
    expect(screen.getByText("Engineer")).toBeInTheDocument();
  });

  it("shows an invalid/expired-token message and no form", async () => {
    vi.spyOn(candidateApi, "getLogistics").mockRejectedValue(
      new ApiError("This link is invalid or has expired.", 400)
    );
    renderAt("/apply/logistics?token=bad");

    expect(await screen.findByText(/This link isn't valid/i)).toBeInTheDocument();
    expect(screen.getByText(/invalid or has expired/i)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /submit details/i })).not.toBeInTheDocument();
  });

  it("shows the already-submitted state and summarises the stored JSON-string submission", async () => {
    vi.spyOn(candidateApi, "getLogistics").mockResolvedValue({
      ...PENDING,
      alreadySubmitted: true,
      logisticsSubmittedAt: "2026-10-05T10:00:00+05:30",
      status: "JD_SHARED",
      logistics: JSON.stringify({
        hasLaptop: true, engagementType: "freelance", availabilityHoursPerWeek: 30, workMode: "wfh",
        connectivityConfirmed: true, notes: "Evenings preferred",
        wifiBandwidthMbps: 100, powerBackupAvailable: true, dedicatedWorkspace: false,
        laptopRamGb: 16, laptopOs: "Linux",
      }),
    });
    renderAt("/apply/logistics?token=abc");

    expect(await screen.findByText(/Details received/i)).toBeInTheDocument();
    expect(screen.getByText(/Thanks, Asha/)).toBeInTheDocument();
    expect(screen.getByText("30 hrs/week")).toBeInTheDocument();
    expect(screen.getByText("Freelance")).toBeInTheDocument();
    expect(screen.getByText("100 Mbps")).toBeInTheDocument();
    expect(screen.getByText("16 GB RAM · Linux")).toBeInTheDocument();
    expect(screen.getByText("Evenings preferred")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /submit details/i })).not.toBeInTheDocument();
  });

  it("submits the Java camelCase payload and shows a confirmation, preventing duplicate submission", async () => {
    vi.spyOn(candidateApi, "getLogistics").mockResolvedValue(PENDING);
    const submit = vi.spyOn(candidateApi, "submitLogistics").mockResolvedValue(SUBMITTED_ACK);
    renderAt("/apply/logistics?token=abc");

    await screen.findByText(/A few quick details/i);
    const hoursInput = document.querySelector('input[type="number"]');
    await userEvent.type(hoursInput, "40");
    await userEvent.click(screen.getByRole("button", { name: /submit details/i }));

    expect(await screen.findByText(/Details received/i)).toBeInTheDocument();
    expect(submit).toHaveBeenCalledTimes(1);
    const [token, payload] = submit.mock.calls[0];
    expect(token).toBe("abc");
    // Every LogisticsSubmitRequest field, under its Java name.
    expect(payload).toEqual({
      hasLaptop: false,
      engagementType: "full_time",
      availabilityHoursPerWeek: 40,
      workMode: "office",
      connectivityConfirmed: false,
      notes: "",
      wifiBandwidthMbps: null,
      powerBackupAvailable: null,
      dedicatedWorkspace: null,
      laptopRamGb: null,
      laptopOs: null,
    });
    for (const key of SNAKE_KEYS) expect(payload).not.toHaveProperty(key);
    expect(screen.getByText("40 hrs/week")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /submit details/i })).not.toBeInTheDocument();
  });

  it("shows a network-failure message on submit without crashing", async () => {
    vi.spyOn(candidateApi, "getLogistics").mockResolvedValue(PENDING);
    vi.spyOn(candidateApi, "submitLogistics").mockRejectedValue(new ApiError("Network error — is the API running?", 0));
    renderAt("/apply/logistics?token=abc");

    await screen.findByText(/A few quick details/i);
    await userEvent.type(document.querySelector('input[type="number"]'), "40");
    await userEvent.click(screen.getByRole("button", { name: /submit details/i }));

    expect(await screen.findByText(/Network error/i)).toBeInTheDocument();
  });

  describe("remote work readiness (freelance + wfh/hybrid)", () => {
    async function renderReady() {
      vi.spyOn(candidateApi, "getLogistics").mockResolvedValue(PENDING);
      renderAt("/apply/logistics?token=abc");
      await screen.findByText(/A few quick details/i);
    }

    it("is hidden by default (full-time / office)", async () => {
      await renderReady();
      expect(screen.queryByText(/Remote work readiness/i)).not.toBeInTheDocument();
    });

    it("appears once engagement is freelance and work mode is wfh", async () => {
      await renderReady();
      const [engagementSelect, workModeSelect] = document.querySelectorAll("select");
      await userEvent.selectOptions(engagementSelect, "freelance");
      await userEvent.selectOptions(workModeSelect, "wfh");

      expect(await screen.findByText(/Remote work readiness/i)).toBeInTheDocument();
    });

    it("disappears again if work mode is switched back to office", async () => {
      await renderReady();
      const [engagementSelect, workModeSelect] = document.querySelectorAll("select");
      await userEvent.selectOptions(engagementSelect, "freelance");
      await userEvent.selectOptions(workModeSelect, "hybrid");
      expect(await screen.findByText(/Remote work readiness/i)).toBeInTheDocument();

      await userEvent.selectOptions(workModeSelect, "office");
      expect(screen.queryByText(/Remote work readiness/i)).not.toBeInTheDocument();
    });

    it("blocks submission until WiFi bandwidth and laptop RAM are filled in", async () => {
      const submit = vi.spyOn(candidateApi, "submitLogistics").mockResolvedValue(SUBMITTED_ACK);
      await renderReady();
      const [engagementSelect, workModeSelect] = document.querySelectorAll("select");
      await userEvent.selectOptions(engagementSelect, "freelance");
      await userEvent.selectOptions(workModeSelect, "wfh");
      await screen.findByText(/Remote work readiness/i);

      const [hoursInput] = document.querySelectorAll('input[type="number"]');
      await userEvent.type(hoursInput, "20");
      await userEvent.click(screen.getByRole("button", { name: /submit details/i }));

      // "WiFi bandwidth" also appears in the field label, so match the
      // error copy specifically rather than risk an ambiguous query.
      expect(await screen.findByText(/required for a remote freelance engagement/i)).toBeInTheDocument();
      expect(submit).not.toHaveBeenCalled();
    });

    it("submits the remote-readiness fields under their Java names", async () => {
      const submit = vi.spyOn(candidateApi, "submitLogistics").mockResolvedValue(SUBMITTED_ACK);
      await renderReady();
      const [engagementSelect, workModeSelect] = document.querySelectorAll("select");
      await userEvent.selectOptions(engagementSelect, "freelance");
      await userEvent.selectOptions(workModeSelect, "wfh");
      await screen.findByText(/Remote work readiness/i);

      const [hoursInput, wifiInput, ramInput] = document.querySelectorAll('input[type="number"]');
      await userEvent.type(hoursInput, "20");
      await userEvent.type(wifiInput, "50");
      await userEvent.type(ramInput, "16");
      await userEvent.click(screen.getByRole("button", { name: /submit details/i }));

      expect(await screen.findByText(/Details received/i)).toBeInTheDocument();
      const payload = submit.mock.calls[0][1];
      expect(payload).toMatchObject({
        engagementType: "freelance", workMode: "wfh", availabilityHoursPerWeek: 20,
        wifiBandwidthMbps: 50, laptopRamGb: 16, laptopOs: "Windows",
        powerBackupAvailable: false, dedicatedWorkspace: false,
      });
      for (const key of SNAKE_KEYS) expect(payload).not.toHaveProperty(key);
    });
  });
});

describe("candidateApi logistics calls", () => {
  it("GET and POST go to /application-logistics/{token} (Application Service), token URL-encoded", async () => {
    const get = vi.spyOn(api, "get").mockResolvedValue(PENDING);
    const post = vi.spyOn(api, "post").mockResolvedValue(SUBMITTED_ACK);

    await expect(candidateApi.getLogistics("a/b c")).resolves.toEqual(PENDING);
    await candidateApi.submitLogistics("a/b c", { hasLaptop: true });

    expect(get).toHaveBeenCalledWith("/application-logistics/a%2Fb%20c");
    expect(post).toHaveBeenCalledWith("/application-logistics/a%2Fb%20c", { hasLaptop: true });
  });
});
