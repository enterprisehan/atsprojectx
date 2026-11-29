// Settings → Requirement options: Admin / Management manage the tenant's
// configurable business options (Job Service V19) without code changes.
//
// Everything on this screen comes from the backend: the categories, each
// category's attribute schema (which drives the attribute editors below), and
// the options. Codes are permanent; options are deactivated, never deleted.
// Changes that would affect jobs already using an option show their impact and
// need confirmation; changes that would silently alter saved jobs are refused
// by the server and explained here.
import { useEffect, useMemo, useState } from "react";
import {
  attributeValueLabel, createJobOption, getJobOptions, getOptionCategories, getOptionUsage,
  setJobOptionActive, updateJobOption,
} from "../../lib/jobOptionsApi.js";
import { getRateCardRules } from "../../lib/rateCardApi.js";
import { useToast } from "../../state/ToastContext.jsx";
import { Badge, CenterLoad } from "../ui/primitives.jsx";

const BLANK = { code: "", label: "", description: "", sortOrder: "", attributes: {} };

export default function RequirementOptionsAdmin() {
  const toast = useToast();
  const [categories, setCategories] = useState(null);
  const [options, setOptions] = useState({});
  const [active, setActive] = useState(null);
  const [error, setError] = useState(null);
  const [form, setForm] = useState(null); // { mode: "create" | "edit", option?, values }
  const [saving, setSaving] = useState(false);
  const [busy, setBusy] = useState(null);
  // External code sources named by attribute schemas (no list is hard-coded here).
  const [externalSources, setExternalSources] = useState({});

  async function load() {
    try {
      const [cats, opts] = await Promise.all([getOptionCategories(), getJobOptions([], { includeInactive: true })]);
      setCategories(cats);
      setOptions(opts);
      setActive((a) => a || cats[0]?.code || null);
    } catch (err) { setError(err); }
  }

  useEffect(() => {
    load();
    getRateCardRules()
      .then((rules) => setExternalSources({
        RATE_CARD_FREELANCER_BILLING_TYPES: rules?.byEmploymentType?.FREELANCER?.billingTypes || [],
      }))
      .catch(() => setExternalSources({}));
  }, []);

  const category = useMemo(() => (categories || []).find((c) => c.code === active) || null, [categories, active]);
  const schema = category?.attributeSchema || {};
  const list = options[active] || [];

  function openCreate() {
    setForm({ mode: "create", values: { ...BLANK, attributes: {} } });
  }

  function openEdit(option) {
    setForm({
      mode: "edit", option,
      values: {
        code: option.code, label: option.label, description: option.description || "",
        sortOrder: String(option.sortOrder ?? ""), attributes: { ...(option.attributes || {}) },
      },
    });
  }

  const setValue = (key, value) => setForm((f) => ({ ...f, values: { ...f.values, [key]: value } }));
  const setAttr = (key, value) => setForm((f) => ({
    ...f, values: { ...f.values, attributes: { ...f.values.attributes, [key]: value } },
  }));

  function cleanAttributes(attributes) {
    const out = {};
    for (const [k, v] of Object.entries(attributes || {})) {
      if (v === "" || v === null || v === undefined) continue;
      if (Array.isArray(v) && v.length === 0) continue;
      out[k] = v;
    }
    return out;
  }

  async function save(e) {
    e.preventDefault();
    const v = form.values;
    if (!v.label.trim()) { toast("Label is required", "err"); return; }
    const sortOrder = v.sortOrder === "" ? null : Number(v.sortOrder);
    const attributes = cleanAttributes(v.attributes);
    setSaving(true);
    try {
      if (form.mode === "create") {
        await createJobOption(active, {
          code: v.code.trim(), label: v.label.trim(), description: v.description.trim() || null, sortOrder, attributes,
        });
        toast("Option added");
      } else {
        const body = {
          label: v.label.trim(), description: v.description.trim() || null, sortOrder, attributes,
          version: form.option.version,
        };
        try {
          await updateJobOption(active, form.option.code, body);
        } catch (err) {
          if (err.code !== "JOB_OPTION_IMPACT_ACKNOWLEDGEMENT_REQUIRED") throw err;
          if (!window.confirm(`${err.message}\n\n${(err.details || []).join(", ")}\n\nApply the change?`)) return;
          await updateJobOption(active, form.option.code, { ...body, acknowledgeImpact: true });
        }
        toast("Option updated");
      }
      setForm(null);
      await load();
    } catch (err) {
      toast(err.details?.length ? `${err.message} (${err.details.join(", ")})` : err.message, "err");
    } finally { setSaving(false); }
  }

  async function toggle(option) {
    setBusy(option.code);
    try {
      if (option.active) {
        const usage = await getOptionUsage(active, option.code);
        const msg = usage?.totalJobs
          ? `${usage.totalJobs} job(s) use "${option.label}" (${usage.openJobs} open). They keep it, but it can no `
            + "longer be chosen for new or changed jobs. Deactivate?"
          : `Deactivate "${option.label}"? It can be activated again later.`;
        if (!window.confirm(msg)) return;
      }
      await setJobOptionActive(active, option.code, !option.active);
      toast(option.active ? "Option deactivated" : "Option activated");
      await load();
    } catch (err) { toast(err.message, "err"); }
    finally { setBusy(null); }
  }

  function describeAttributes(option) {
    return Object.entries(option.attributes || {}).map(([k, v]) => {
      const rule = schema[k] || {};
      const label = rule.label || k;
      if (rule.type === "boolean") return v ? label : null;
      if (rule.type === "enum") return `${label}: ${attributeValueLabel(category, k, v)}`;
      if (Array.isArray(v)) return `${label}: ${v.join(", ") || "any"}`;
      return `${label}: ${v}`;
    }).filter(Boolean).join(" · ");
  }

  if (error) return <div className="card card-pad">Requirement options could not be loaded: {error.message}</div>;
  if (!categories) return <div className="card card-pad"><CenterLoad /></div>;

  return (
    <div className="card card-pad" style={{ background: "var(--surface)" }} aria-label="Requirement options">
      <h3 style={{ fontSize: "14px", fontWeight: 700, marginBottom: 4 }}>Requirement options</h3>
      <p className="hint" style={{ marginBottom: 14 }}>
        The choices offered on freelancer requirements. Codes are permanent; deactivate an option instead of deleting
        it — jobs that already use it keep it.
      </p>

      <div className="pillset" role="tablist" style={{ marginBottom: 12 }}>
        {categories.map((c) => (
          <button key={c.code} type="button" role="tab" aria-selected={c.code === active}
            className={`pill${c.code === active ? " on" : ""}`}
            onClick={() => { setActive(c.code); setForm(null); }}>
            {c.label}
          </button>
        ))}
      </div>
      {category?.description && <p className="hint" style={{ marginBottom: 10 }}>{category.description}</p>}

      <table className="table" style={{ width: "100%" }}>
        <thead>
          <tr><th>Label</th><th>Code</th><th>Settings</th><th>Status</th><th /></tr>
        </thead>
        <tbody>
          {list.map((o) => (
            <tr key={o.code} data-testid="job-option-row">
              <td>{o.label}{o.description ? <div className="hint">{o.description}</div> : null}</td>
              <td><code>{o.code}</code></td>
              <td className="hint">{describeAttributes(o) || "—"}</td>
              <td><Badge text={o.active ? "Active" : "Inactive"} color={o.active ? "green" : "gray"} /></td>
              <td style={{ whiteSpace: "nowrap" }}>
                <button type="button" className="btn btn-sm" onClick={() => openEdit(o)}>Edit</button>{" "}
                <button type="button" className="btn btn-sm" disabled={busy === o.code} onClick={() => toggle(o)}>
                  {o.active ? "Deactivate" : "Activate"}
                </button>
              </td>
            </tr>
          ))}
          {list.length === 0 && <tr><td colSpan={5} className="hint">No options yet.</td></tr>}
        </tbody>
      </table>

      {!form && (
        <button type="button" className="btn btn-primary" style={{ marginTop: 12 }} onClick={openCreate}>
          ＋ Add option
        </button>
      )}

      {form && (
        <form className="card card-pad" style={{ marginTop: 12 }} onSubmit={save} noValidate>
          <h4 style={{ marginBottom: 10 }}>
            {form.mode === "create" ? `New ${category?.label?.toLowerCase() || "option"}` : `Edit ${form.option.label}`}
          </h4>
          <div className="grid-2">
            <div className="field">
              <label htmlFor="opt-code">Code *</label>
              <input id="opt-code" value={form.values.code} disabled={form.mode === "edit"}
                placeholder="e.g. DAILY_RATE"
                onChange={(e) => setValue("code", e.target.value.toUpperCase().replace(/[^A-Z0-9_]/g, ""))} />
              <div className="hint">Permanent identifier; cannot be changed later.</div>
            </div>
            <div className="field">
              <label htmlFor="opt-label">Label *</label>
              <input id="opt-label" value={form.values.label} onChange={(e) => setValue("label", e.target.value)} />
            </div>
            <div className="field">
              <label htmlFor="opt-description">Description</label>
              <input id="opt-description" value={form.values.description}
                onChange={(e) => setValue("description", e.target.value)} />
            </div>
            <div className="field">
              <label htmlFor="opt-order">Display order</label>
              <input id="opt-order" inputMode="numeric" value={form.values.sortOrder}
                onChange={(e) => setValue("sortOrder", e.target.value.replace(/\D/g, ""))} />
            </div>
          </div>

          {Object.entries(schema).map(([key, rule]) => (
            <AttributeEditor key={key} name={key} rule={rule} value={form.values.attributes[key]}
              onChange={(v) => setAttr(key, v)} options={options} externalSources={externalSources} />
          ))}

          <div className="chip-row" style={{ marginTop: 10 }}>
            <button type="button" className="btn" onClick={() => setForm(null)}>Cancel</button>
            <button type="submit" className="btn btn-primary" disabled={saving}>
              {saving ? "Saving…" : form.mode === "create" ? "Add option" : "Save changes"}
            </button>
          </div>
        </form>
      )}
    </div>
  );
}

/** One attribute input, chosen by the schema's declared type. */
function AttributeEditor({ name, rule, value, onChange, options, externalSources }) {
  const id = `opt-attr-${name}`;
  const label = `${rule.label || name}${rule.required ? " *" : ""}`;
  if (rule.type === "boolean") {
    return (
      <div className="field">
        <label htmlFor={id} style={{ display: "flex", gap: 8, alignItems: "center" }}>
          <input id={id} type="checkbox" checked={!!value} onChange={(e) => onChange(e.target.checked)} />
          {rule.label || name}
        </label>
      </div>
    );
  }
  if (rule.type === "enum") {
    return (
      <div className="field">
        <label htmlFor={id}>{label}</label>
        <select id={id} value={value || ""} onChange={(e) => onChange(e.target.value)}>
          <option value="">— Select —</option>
          {(rule.values || []).map((v) => <option key={v.code} value={v.code}>{v.label}</option>)}
        </select>
      </div>
    );
  }
  if (rule.type === "optionCodes") {
    const choices = options[rule.category] || [];
    const selected = Array.isArray(value) ? value : [];
    return (
      <div className="field">
        <label>{label}</label>
        <div className="pillset">
          {choices.map((o) => (
            <button key={o.code} type="button" className={`pill${selected.includes(o.code) ? " on" : ""}`}
              onClick={() => onChange(selected.includes(o.code)
                ? selected.filter((c) => c !== o.code) : [...selected, o.code])}>
              {o.label}
            </button>
          ))}
        </div>
      </div>
    );
  }
  if (rule.type === "externalCode") {
    const source = externalSources[rule.source];
    return (
      <div className="field">
        <label htmlFor={id}>{label}</label>
        {Array.isArray(source) && source.length ? (
          <select id={id} value={value || ""} onChange={(e) => onChange(e.target.value)}>
            <option value="">None — staff choose it</option>
            {source.map((code) => <option key={code} value={code}>{code}</option>)}
          </select>
        ) : (
          <input id={id} value={value || ""} placeholder="Code, e.g. HOURLY"
            onChange={(e) => onChange(e.target.value.toUpperCase().replace(/[^A-Z0-9_]/g, ""))} />
        )}
      </div>
    );
  }
  return null;
}
