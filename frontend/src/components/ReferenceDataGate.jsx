// Renders the app once Job Service's workflow reference data (employment types,
// work modes — V20) has loaded, so every synchronous label/rule lookup in
// lib/employmentTypes.js and lib/referenceData.js has data. It is one small,
// public, cacheable request. If it fails, the app still renders (codes are shown
// instead of labels) with a retry banner, rather than locking people out.
import { useEffect, useState } from "react";
import { isReferenceLoaded, loadReference } from "../lib/referenceData.js";

export default function ReferenceDataGate({ children }) {
  const [state, setState] = useState(isReferenceLoaded() ? "ready" : "loading");

  const load = () => {
    setState("loading");
    loadReference().then(() => setState("ready")).catch(() => setState("failed"));
  };

  useEffect(() => {
    if (!isReferenceLoaded()) load();
  }, []);

  if (state === "loading") {
    return <div style={{ padding: 32, textAlign: "center" }} className="muted" role="status">Loading…</div>;
  }
  return (
    <>
      {state === "failed" && (
        <div className="notice-bar" role="alert" style={{ margin: 8 }}>
          Some reference data could not be loaded, so codes may show instead of names.{" "}
          <button type="button" className="btn btn-sm" onClick={load}>Retry</button>
        </div>
      )}
      {children}
    </>
  );
}
