// Configurable requirement options (Job Service, V19). Business choices such as
// pricing models, payment bases, engagement types and availability options are
// DATA, managed by Admin / Management: nothing here or in any component may
// hard-code them. Forms and pages load them from these endpoints and refer to
// options only by their immutable `code`; labels are display-only.
//
//   GET  /jobs/option-categories                         → [{ code, label, selection, requiredForFreelancer, attributeSchema }]
//   GET  /jobs/options?categories=A,B&includeInactive=   → { A: [option], B: [option] }
//   GET  /jobs/options/{category}/{code}/usage            → { openJobs, totalJobs }
//   POST /jobs/options/{category}                         { code, label, description, sortOrder, attributes }
//   PUT  /jobs/options/{category}/{code}                  { label, description, sortOrder, attributes, version, acknowledgeImpact }
//   POST /jobs/options/{category}/{code}/deactivate | /activate
import { useCallback, useEffect, useState } from "react";
import { api, unwrap } from "./api.js";

const enc = encodeURIComponent;

export async function getOptionCategories() {
  return unwrap(await api.get("/jobs/option-categories")) || [];
}

/** Options grouped by category code. Active only unless includeInactive. */
export async function getJobOptions(categories = [], { includeInactive = false } = {}) {
  const params = new URLSearchParams();
  if (categories.length) params.set("categories", categories.join(","));
  if (includeInactive) params.set("includeInactive", "true");
  const qs = params.toString();
  return unwrap(await api.get(`/jobs/options${qs ? `?${qs}` : ""}`)) || {};
}

export async function getOptionUsage(category, code) {
  return unwrap(await api.get(`/jobs/options/${enc(category)}/${enc(code)}/usage`));
}

export const createJobOption = async (category, body) =>
  unwrap(await api.post(`/jobs/options/${enc(category)}`, body));

export const updateJobOption = async (category, code, body) =>
  unwrap(await api.put(`/jobs/options/${enc(category)}/${enc(code)}`, body));

export const setJobOptionActive = async (category, code, active) =>
  unwrap(await api.post(`/jobs/options/${enc(category)}/${enc(code)}/${active ? "activate" : "deactivate"}`));

/** The display label of an enum attribute value, from the category's schema. */
export function attributeValueLabel(category, key, value) {
  const values = category?.attributeSchema?.[key]?.values;
  return (Array.isArray(values) && values.find((v) => v.code === value)?.label) || value;
}

/**
 * Loads option categories and options for a form. `options[category]` lists the
 * selectable (active) ones; `byCode(category, code)` also finds inactive ones,
 * so a saved job's deactivated choice can still be shown.
 */
export function useJobOptions(categories, { enabled = true } = {}) {
  const key = (categories || []).join(",");
  const [state, setState] = useState({ loading: true, error: null, categories: [], all: {} });

  const load = useCallback(async () => {
    if (!enabled) return;
    setState((s) => ({ ...s, loading: true, error: null }));
    try {
      const wanted = key ? key.split(",") : [];
      const [cats, all] = await Promise.all([
        getOptionCategories(),
        getJobOptions(wanted, { includeInactive: true }),
      ]);
      setState({ loading: false, error: null, categories: cats, all });
    } catch (error) {
      setState({ loading: false, error, categories: [], all: {} });
    }
  }, [key, enabled]);

  useEffect(() => { load(); }, [load]);

  const options = {};
  for (const [cat, list] of Object.entries(state.all)) options[cat] = (list || []).filter((o) => o.active);
  return {
    ...state,
    options,
    category: (code) => state.categories.find((c) => c.code === code) || null,
    byCode: (cat, code) => (state.all[cat] || []).find((o) => o.code === code) || null,
    reload: load,
  };
}
