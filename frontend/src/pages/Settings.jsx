import React, { useState, useEffect } from "react";
import { Settings as SettingsIcon, Save, Globe, Shield, ExternalLink, Check, AlertCircle } from "lucide-react";
import { loadSettings, saveSettings, DEFAULT_SETTINGS } from "../lib/settings.js";
import { useToast } from "../state/ToastContext.jsx";
import { CenterLoad } from "../components/ui/primitives.jsx";
import { useAuth } from "../state/AuthContext.jsx";
import { PERM } from "../lib/constants.js";
import RequirementOptionsAdmin from "../components/settings/RequirementOptionsAdmin.jsx";
import { Button } from "../components/ui/Button.jsx";

export default function Settings() {
  const toast = useToast();
  const auth = useAuth();
  // P1: job.manage held by a tenant-wide role (the server enforces the same rule).
  const canManageOptions = !!auth?.isManagement && auth.has(PERM.JOB);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [settings, setSettings] = useState(DEFAULT_SETTINGS);

  useEffect(() => {
    let mounted = true;
    loadSettings().then((loaded) => {
      if (mounted) {
        setSettings(loaded);
        setLoading(false);
      }
    });
    return () => {
      mounted = false;
    };
  }, []);

  const handleSave = async () => {
    setSaving(true);
    try {
      const updated = await saveSettings({
        careers_url: settings.careers_url,
        careers_status: settings.careers_status,
        captcha_enabled: settings.captcha_enabled,
      });
      setSettings((prev) => ({ ...prev, ...updated }));
      toast("Settings saved successfully");
    } catch {
      toast("Failed to save settings", "err");
    } finally {
      setSaving(false);
    }
  };

  if (loading) {
    return <CenterLoad />;
  }

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-4 bg-surface p-5 border border-border rounded-2xl shadow-xs">
        <div>
          <h1 className="text-xl font-bold text-text flex items-center gap-2">
            <div className="w-8 h-8 rounded-xl bg-primary/10 border border-primary/20 flex items-center justify-center text-primary">
              <SettingsIcon className="w-4 h-4" />
            </div>
            <span>Settings</span>
          </h1>
          <p className="text-xs text-text-muted mt-1">
            Configure portal endpoints, public careers branding, and distribution channels.
          </p>
        </div>

        <Button
          variant="primary"
          icon={Save}
          loading={saving}
          onClick={handleSave}
        >
          Save Settings
        </Button>
      </div>

      <div className="p-3.5 rounded-2xl bg-primary/5 border border-primary/15 text-xs text-text flex items-center gap-2.5">
        <span className="text-primary font-bold">⚙ Feature Configuration:</span>
        <span className="text-text-muted">Configure custom LinkedIn and Han Careers posting credentials and parameters.</span>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-6 items-start">
        {/* Han Careers Portal Card */}
        <div className="p-6 rounded-2xl border border-border bg-surface shadow-xs space-y-4">
          <div className="flex items-center gap-2 pb-2 border-b border-border">
            <Globe className="w-4 h-4 text-primary" />
            <h3 className="text-sm font-bold text-text">Han Careers Portal Settings</h3>
          </div>

          <div className="space-y-3.5">
            <div className="space-y-1">
              <label className="text-xs font-semibold text-text-muted">Careers Portal URL</label>
              <input
                type="text"
                value={settings.careers_url}
                onChange={(e) => setSettings({ ...settings, careers_url: e.target.value })}
                placeholder="e.g. https://careers.yourcompany.com/careers"
                className="w-full text-xs px-3 py-2 rounded-xl border border-border bg-surface-2 text-text focus:outline-none focus:ring-1.5 focus:ring-primary shadow-2xs"
              />
            </div>

            <div className="space-y-1">
              <label className="text-xs font-semibold text-text-muted">Careers Portal Status</label>
              <select
                value={settings.careers_status}
                onChange={(e) => setSettings({ ...settings, careers_status: e.target.value })}
                className="w-full text-xs px-3 py-2 rounded-xl border border-border bg-surface-2 text-text focus:outline-none focus:ring-1.5 focus:ring-primary shadow-2xs cursor-pointer"
              >
                <option value="Active">Active</option>
                <option value="Inactive">Inactive</option>
              </select>
            </div>

            <label className="flex items-start gap-3 p-3 rounded-xl bg-surface-2/60 border border-border/80 cursor-pointer mt-2 hover:bg-surface-2 transition-colors">
              <input
                type="checkbox"
                checked={settings.captcha_enabled}
                onChange={(e) => setSettings({ ...settings, captcha_enabled: e.target.checked })}
                className="w-4 h-4 rounded border-border text-primary focus:ring-primary/20 mt-0.5"
              />
              <div className="flex-1">
                <div className="text-xs font-bold text-text">Enable CAPTCHA Protection</div>
                <div className="text-[11px] text-text-muted mt-0.5">Require CAPTCHA validation on candidate application forms.</div>
              </div>
            </label>
          </div>
        </div>

        {/* LinkedIn Apply Connect Card */}
        <div className="p-6 rounded-2xl border border-border bg-surface shadow-xs space-y-4">
          <div className="flex items-center justify-between pb-2 border-b border-border">
            <div className="flex items-center gap-2">
              <ExternalLink className="w-4 h-4 text-primary" />
              <h3 className="text-sm font-bold text-text">LinkedIn Apply Connect</h3>
            </div>
            <span
              className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold border ${
                settings.linkedin_status === "CONNECTED"
                  ? "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20"
                  : settings.linkedin_status === "ERROR"
                  ? "bg-danger/10 text-danger border-danger/20"
                  : "bg-surface-2 text-text-muted border-border"
              }`}
            >
              {settings.linkedin_status}
            </span>
          </div>

          <div className="space-y-3.5">
            <dl className="grid grid-cols-2 gap-3 text-xs">
              <dt className="text-text-muted font-medium">Integration Enabled</dt>
              <dd className="font-semibold text-text">{settings.linkedin_enabled ? "Yes" : "No"}</dd>

              <dt className="text-text-muted font-medium">Organization Configured</dt>
              <dd className="font-semibold text-text">{settings.linkedin_organization_configured ? "Yes URN Configured" : "No"}</dd>

              <dt className="text-text-muted font-medium">Webhook Configured</dt>
              <dd className="font-semibold text-text">{settings.linkedin_webhook_configured ? "Yes Endpoint Active" : "No"}</dd>

              <dt className="text-text-muted font-medium">Last Sync Activity</dt>
              <dd className="font-semibold text-text">
                {settings.linkedin_last_sync ? new Date(settings.linkedin_last_sync).toLocaleString() : "Never"}
              </dd>
            </dl>

            {settings.linkedin_last_error && (
              <div className="p-3 rounded-xl bg-danger/10 border border-danger/20 text-xs text-danger space-y-0.5">
                <strong>Last Sync Error:</strong> {settings.linkedin_last_error}
              </div>
            )}

            <div className="p-3 rounded-xl bg-surface-2 border-l-4 border-l-primary border border-border text-[11px] text-text-muted leading-relaxed">
              🔒 <strong>Secure Configuration:</strong> secrets and auth tokens are loaded securely via backend environment configurations and are never exposed to the client interface.
            </div>
          </div>
        </div>
      </div>

      {canManageOptions && (
        <div className="mt-6">
          <RequirementOptionsAdmin />
        </div>
      )}
    </div>
  );
}
