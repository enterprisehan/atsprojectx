import { api, unwrap } from "./api.js";

const STORAGE_KEY = "ats_portal_settings";

export const DEFAULT_SETTINGS = {
  careers_url: "",
  careers_status: "Active",
  captcha_enabled: true,
  linkedin_enabled: false,
  linkedin_connected: false,
  linkedin_status: "NOT CONNECTED",
  linkedin_organization_configured: false,
  linkedin_webhook_configured: false,
  linkedin_last_sync: null,
  linkedin_last_error: null,
};

function readLocal() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) return JSON.parse(raw);
  } catch {
    // Ignore localStorage read errors
  }
  return null;
}

function writeLocal(data) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(data));
  } catch {
    // Ignore localStorage write errors
  }
}

/**
 * Loads portal settings from server, falling back to local storage
 * if the backend endpoint is not yet migrated.
 */
export async function loadSettings() {
  const local = readLocal();
  try {
    const res = await api.get("/settings");
    const data = unwrap(res) || res?.data || res;
    if (data && typeof data === "object") {
      const merged = { ...DEFAULT_SETTINGS, ...data };
      writeLocal(merged);
      return { ...merged, isLocal: false };
    }
  } catch {
    // Backend endpoint not migrated yet; fall back to local persistence
  }

  return {
    ...DEFAULT_SETTINGS,
    ...(local || {}),
    isLocal: true,
  };
}

/**
 * Saves portal settings, persisting locally and attempting server sync.
 */
export async function saveSettings(payload) {
  const current = readLocal() || DEFAULT_SETTINGS;
  const merged = { ...current, ...payload };
  writeLocal(merged);

  let synced = false;
  try {
    await api.post("/settings", payload);
    synced = true;
  } catch {
    // Server not migrated yet; locally saved
  }

  return { ...merged, isLocal: !synced };
}
