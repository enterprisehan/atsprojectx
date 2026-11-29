// Workflow reference data (Job Service V20, decision D5): employment types and
// work modes, with their labels and rules, served read-only by
// GET /api/v1/jobs/reference from the backend enums. They decide which workflow
// runs, so they are not admin-editable — but the frontend must not keep its own
// copy either. This module loads them once per page load and gives synchronous
// accessors; <ReferenceDataGate> (main.jsx) renders the app once they are loaded.
//
// Unknown codes fall back to the code itself, never to a list kept here.
import { useEffect, useState } from "react";
import { api, unwrap } from "./api.js";

const EMPTY = { employmentTypes: [], workModes: [] };
let reference = EMPTY;
let loading = null;
const listeners = new Set();

function publish(next) {
  reference = next || EMPTY;
  listeners.forEach((fn) => fn(reference));
}

/** Loads the reference data once; later calls reuse the same request. */
export function loadReference() {
  if (!loading) {
    loading = api.get("/jobs/reference")
      .then((r) => { publish(unwrap(r) || EMPTY); return reference; })
      .catch((err) => { loading = null; throw err; });
  }
  return loading;
}

export const getReference = () => reference;
export const isReferenceLoaded = () => reference !== EMPTY;

export const employmentTypeList = () => reference.employmentTypes || [];
export const workModeList = () => reference.workModes || [];
export const findEmploymentType = (code) => employmentTypeList().find((t) => t.code === code) || null;
export const findEmploymentTypeByLabel = (label) => employmentTypeList().find((t) => t.label === label) || null;
export const findWorkMode = (code) => workModeList().find((m) => m.code === code) || null;
export const findWorkModeByLabel = (label) => workModeList().find((m) => m.label === label) || null;

/** React hook: re-renders when the reference data arrives. */
export function useReference() {
  const [value, setValue] = useState(reference);
  useEffect(() => {
    listeners.add(setValue);
    if (!isReferenceLoaded()) loadReference().catch(() => { /* gate shows the error */ });
    else setValue(reference);
    return () => listeners.delete(setValue);
  }, []);
  return value;
}

/** Test seam: install reference data without a request (vitest setup / individual tests). */
export function setReferenceForTests(data) {
  loading = data ? Promise.resolve(data) : null;
  publish(data);
}
