import React, { useState } from "react";
import { useSearchParams } from "react-router-dom";
import { CheckCircle2, ClipboardList, Laptop, Wifi, BatteryCharging, Home } from "lucide-react";
import { useAsync } from "../../hooks/useAsync.js";
import { getLogistics, submitLogistics } from "../../lib/candidateApi.js";
import { recordLogisticsSubmittedNotification } from "../../lib/notificationStore.js";
import { unwrap } from "../../lib/api.js";
import { PublicLayout } from "../../components/layout/PublicLayout.jsx";
import { Button } from "../../components/ui/Button.jsx";
import { FormField, SelectInput, Checkbox, Switch, TextareaInput } from "../../components/ui/Input.jsx";
import { CardSkeleton } from "../../components/ui/Skeletons.jsx";

const ENGAGEMENT_OPTIONS = [
  ["full_time", "Full-time"],
  ["freelance", "Freelance"],
];
const WORK_MODE_OPTIONS = [
  ["office", "Office"],
  ["wfh", "Work from home"],
  ["hybrid", "Hybrid"],
];
const OS_OPTIONS = [
  ["Windows", "Windows"],
  ["macOS", "macOS"],
  ["Linux", "Linux"],
  ["Other", "Other"],
];
const REMOTE_MODES = new Set(["wfh", "hybrid"]);

// A freelancer working wfh/hybrid relies on their own setup — mirrors
// LogisticsSubmit._require_remote_readiness_for_freelance on the backend,
// which is the rule actually enforced; this only drives the UI.
function needsRemoteReadiness(form) {
  return form.engagement_type === "freelance" && REMOTE_MODES.has(form.work_mode);
}

function Section({ icon: Icon, title, subtitle, children }) {
  return (
    <div className="mb-6">
      <div className="flex items-center gap-2 mb-3">
        {Icon ? (
          <div className="w-7 h-7 rounded-lg flex items-center justify-center bg-indigo-500/10 shrink-0">
            <Icon className="w-4 h-4 text-indigo-500" />
          </div>
        ) : null}
        <div>
          <h2 className="text-sm font-bold text-text">{title}</h2>
          {subtitle ? <p className="text-xs text-text-muted">{subtitle}</p> : null}
        </div>
      </div>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-x-4">{children}</div>
    </div>
  );
}

// The stored submission comes back as a JSON string (camelCase keys, as
// Application Service wrote it); an unparsable value simply shows no summary.
function parseStoredLogistics(raw) {
  if (!raw) return null;
  if (typeof raw !== "string") return raw;
  try { return JSON.parse(raw); } catch { return null; }
}

function SubmittedSummary({ logistics }) {
  if (!logistics) return null;
  const rows = [
    ["Has laptop", logistics.hasLaptop ? "Yes" : "No"],
    ["Engagement type", logistics.engagementType === "full_time" ? "Full-time" : "Freelance"],
    ["Availability", `${logistics.availabilityHoursPerWeek} hrs/week`],
    ["Work mode", logistics.workMode],
    ["Connectivity confirmed", logistics.connectivityConfirmed ? "Yes" : "No"],
  ];
  if (logistics.wifiBandwidthMbps != null) {
    rows.push(
      ["WiFi bandwidth", `${logistics.wifiBandwidthMbps} Mbps`],
      ["Power backup", logistics.powerBackupAvailable ? "Yes" : "No"],
      ["Dedicated workspace", logistics.dedicatedWorkspace ? "Yes" : "No"],
      ["Laptop specs", [logistics.laptopRamGb ? `${logistics.laptopRamGb} GB RAM` : null, logistics.laptopOs].filter(Boolean).join(" · ")],
    );
  }
  if (logistics.notes) rows.push(["Notes", logistics.notes]);

  return (
    <dl className="grid grid-cols-2 gap-x-4 gap-y-2.5 text-sm p-4 rounded-xl border border-border bg-surface-2">
      {rows.map(([label, value]) => (
        <React.Fragment key={label}>
          <dt className="text-text-muted capitalize">{label}</dt>
          <dd className="text-text font-medium">{value || "—"}</dd>
        </React.Fragment>
      ))}
    </dl>
  );
}

export default function LogisticsForm() {
  const [params] = useSearchParams();
  const token = params.get("token") || "";
  // Application Service returns LogisticsResponse bare: { applicationId,
  // candidateName, jobTitle, alreadySubmitted, logistics, logisticsSubmittedAt,
  // status }, with `logistics` being the stored submission as a JSON string.
  const { data, loading, error } = useAsync(() => getLogistics(token).then(unwrap), [token]);

  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState(null);
  const [submitted, setSubmitted] = useState(null);
  const [form, setForm] = useState({
    has_laptop: false,
    engagement_type: "full_time",
    availability_hours_per_week: "",
    work_mode: "office",
    connectivity_confirmed: false,
    notes: "",
    wifi_bandwidth_mbps: "",
    power_backup_available: false,
    dedicated_workspace: false,
    laptop_ram_gb: "",
    laptop_os: "Windows",
  });
  const remoteReadinessRequired = needsRemoteReadiness(form);

  function set(patch) {
    setForm((f) => ({ ...f, ...patch }));
  }

  async function onSubmit(e) {
    e.preventDefault();
    setSubmitError(null);
    if (!form.availability_hours_per_week || Number(form.availability_hours_per_week) <= 0) {
      setSubmitError("Enter your weekly availability in hours.");
      return;
    }
    if (remoteReadinessRequired && (!form.wifi_bandwidth_mbps || Number(form.wifi_bandwidth_mbps) <= 0)) {
      setSubmitError("Enter your available WiFi bandwidth — required for a remote freelance engagement.");
      return;
    }
    if (remoteReadinessRequired && (!form.laptop_ram_gb || Number(form.laptop_ram_gb) <= 0)) {
      setSubmitError("Enter your laptop's RAM — required for a remote freelance engagement.");
      return;
    }
    setSubmitting(true);
    try {
      // LogisticsSubmitRequest binds camelCase; snake_case keys would be
      // ignored and its required fields would then fail validation.
      const payload = {
        hasLaptop: form.has_laptop,
        engagementType: form.engagement_type,
        availabilityHoursPerWeek: Number(form.availability_hours_per_week),
        workMode: form.work_mode,
        connectivityConfirmed: form.connectivity_confirmed,
        notes: form.notes,
        wifiBandwidthMbps: remoteReadinessRequired ? Number(form.wifi_bandwidth_mbps) : null,
        powerBackupAvailable: remoteReadinessRequired ? form.power_backup_available : null,
        dedicatedWorkspace: remoteReadinessRequired ? form.dedicated_workspace : null,
        laptopRamGb: remoteReadinessRequired ? Number(form.laptop_ram_gb) : null,
        laptopOs: remoteReadinessRequired ? form.laptop_os : null,
      };
      await submitLogistics(token, payload);
      setSubmitted(payload);
      recordLogisticsSubmittedNotification({
        candidateName: data?.candidateName,
        candidateId: data?.candidateId || data?.applicationId,
        jobTitle: data?.jobTitle,
      });
    } catch (err) {
      setSubmitError(err.message || "Something went wrong. Please try again.");
    } finally {
      setSubmitting(false);
    }
  }

  if (!token) {
    return (
      <PublicLayout>
        <StateMessage title="Link incomplete" body="This link is missing its access token. Please use the link from your email exactly as sent." />
      </PublicLayout>
    );
  }

  if (loading) {
    return (
      <PublicLayout maxWidth="max-w-xl">
        <CardSkeleton />
      </PublicLayout>
    );
  }

  if (error) {
    return (
      <PublicLayout>
        <StateMessage title="This link isn't valid" body={error.message || "This link is invalid or has expired."} />
      </PublicLayout>
    );
  }

  if (submitted || data?.alreadySubmitted) {
    return (
      <PublicLayout maxWidth="max-w-xl">
        <div className="flex flex-col items-center text-center gap-3 mb-5">
          <div className="w-14 h-14 rounded-full bg-emerald-500/10 flex items-center justify-center">
            <CheckCircle2 className="w-8 h-8 text-emerald-500" />
          </div>
          <h1 className="text-lg font-bold text-text">Details received</h1>
          <p className="text-sm text-text-muted">
            Thanks{data?.candidateName ? `, ${data.candidateName}` : ""} — we've recorded your
            logistics details for {data?.jobTitle || "this role"}.
          </p>
        </div>
        <SubmittedSummary logistics={submitted || parseStoredLogistics(data?.logistics)} />
      </PublicLayout>
    );
  }

  return (
    <PublicLayout maxWidth="max-w-xl">
      <div className="flex items-center gap-2.5 mb-1">
        <div className="w-9 h-9 rounded-xl bg-indigo-500/10 flex items-center justify-center shrink-0">
          <ClipboardList className="w-5 h-5 text-indigo-500" />
        </div>
        <div>
          <h1 className="text-lg font-bold text-text leading-tight">A few quick details</h1>
          <p className="text-xs text-text-muted">Takes under a minute</p>
        </div>
      </div>
      <p className="text-sm text-text-muted mb-6 mt-3">
        {data?.candidateName ? `Hi ${data.candidateName}, before` : "Before"} we proceed with your
        application for <span className="font-medium text-text">{data?.jobTitle || "this role"}</span>,
        please confirm the following.
      </p>

      <form onSubmit={onSubmit}>
        <Section icon={Laptop} title="Your setup" subtitle="Equipment and engagement">
          <FormField label="Do you have a working laptop?" className="sm:col-span-2">
            <Checkbox
              label="Yes, I have a working laptop"
              checked={form.has_laptop}
              onChange={(e) => set({ has_laptop: e.target.checked })}
            />
          </FormField>
          <FormField label="Engagement type" required>
            <SelectInput
              options={ENGAGEMENT_OPTIONS}
              value={form.engagement_type}
              onChange={(e) => set({ engagement_type: e.target.value })}
            />
          </FormField>
          <FormField label="Work mode" required>
            <SelectInput
              options={WORK_MODE_OPTIONS}
              value={form.work_mode}
              onChange={(e) => set({ work_mode: e.target.value })}
            />
          </FormField>
          <FormField label="Availability (hours per week)" required>
            <input
              type="number"
              min="1"
              className="w-full h-9.5 px-3 py-2 bg-surface text-text text-sm rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20"
              value={form.availability_hours_per_week}
              onChange={(e) => set({ availability_hours_per_week: e.target.value })}
            />
          </FormField>
          <FormField label="Internet connectivity">
            <Checkbox
              label="I have reliable internet connectivity"
              checked={form.connectivity_confirmed}
              onChange={(e) => set({ connectivity_confirmed: e.target.checked })}
            />
          </FormField>
        </Section>

        {remoteReadinessRequired ? (
          <div className="mb-6 p-4 rounded-xl border border-indigo-500/20 bg-indigo-500/5">
            <div className="flex items-center gap-2 mb-4">
              <Wifi className="w-4 h-4 text-indigo-500" />
              <h2 className="text-sm font-bold text-text">Remote work readiness</h2>
              <span className="text-[10px] font-bold uppercase tracking-wide text-indigo-500 bg-indigo-500/10 px-1.5 py-0.5 rounded">
                Required for remote freelance work
              </span>
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-x-4">
              <FormField label="WiFi bandwidth (Mbps)" required>
                <input
                  type="number"
                  min="1"
                  className="w-full h-9.5 px-3 py-2 bg-surface text-text text-sm rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20"
                  placeholder="e.g. 50"
                  value={form.wifi_bandwidth_mbps}
                  onChange={(e) => set({ wifi_bandwidth_mbps: e.target.value })}
                />
              </FormField>
              <FormField label="Laptop RAM (GB)" required>
                <input
                  type="number"
                  min="1"
                  className="w-full h-9.5 px-3 py-2 bg-surface text-text text-sm rounded-lg border border-border-strong outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-500/20"
                  placeholder="e.g. 16"
                  value={form.laptop_ram_gb}
                  onChange={(e) => set({ laptop_ram_gb: e.target.value })}
                />
              </FormField>
              <FormField label="Laptop operating system" required>
                <SelectInput
                  options={OS_OPTIONS}
                  value={form.laptop_os}
                  onChange={(e) => set({ laptop_os: e.target.value })}
                />
              </FormField>
              <div className="flex flex-col gap-3 justify-center pt-1">
                <div className="flex items-center justify-between gap-2">
                  <span className="flex items-center gap-1.5 text-xs font-semibold text-text-muted">
                    <BatteryCharging className="w-3.5 h-3.5" /> Power backup available
                  </span>
                  <Switch
                    checked={form.power_backup_available}
                    onChange={(v) => set({ power_backup_available: v })}
                  />
                </div>
                <div className="flex items-center justify-between gap-2">
                  <span className="flex items-center gap-1.5 text-xs font-semibold text-text-muted">
                    <Home className="w-3.5 h-3.5" /> Dedicated workspace
                  </span>
                  <Switch
                    checked={form.dedicated_workspace}
                    onChange={(v) => set({ dedicated_workspace: v })}
                  />
                </div>
              </div>
            </div>
          </div>
        ) : null}

        <FormField label="Notes (optional)">
          <TextareaInput
            value={form.notes}
            onChange={(e) => set({ notes: e.target.value })}
            placeholder="Anything else we should know"
          />
        </FormField>

        {submitError ? <p className="text-xs text-red-500 font-medium mb-3">{submitError}</p> : null}

        <Button type="submit" variant="primary" className="w-full mt-2" loading={submitting}>
          Submit details
        </Button>
      </form>
    </PublicLayout>
  );
}

function StateMessage({ title, body }) {
  return (
    <div className="text-center py-4">
      <h1 className="text-lg font-bold text-text mb-1.5">{title}</h1>
      <p className="text-sm text-text-muted">{body}</p>
    </div>
  );
}
