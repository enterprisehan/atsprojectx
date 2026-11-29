import React from "react";
import ReactDOM from "react-dom/client";
import { BrowserRouter } from "react-router-dom";
import App from "./App.jsx";
import { AuthProvider } from "./state/AuthContext.jsx";
import { ThemeProvider } from "./state/ThemeContext.jsx";
import { ToastProvider } from "./state/ToastContext.jsx";
import { ModalProvider } from "./state/ModalContext.jsx";
import ReferenceDataGate from "./components/ReferenceDataGate.jsx";
import { logFrontendEvent } from "./lib/logger.js";
import "./styles.css";

// Global error handlers
window.addEventListener("error", (event) => {
  logFrontendEvent({
    level: "ERROR",
    loggerName: "window.onerror",
    message: event.message || "Uncaught window error",
    errorType: "RUNTIME_ERROR",
    stackTrace: event.error?.stack || null,
    pageUrl: window.location.pathname,
  });
});

window.addEventListener("unhandledrejection", (event) => {
  const reason = event.reason;
  logFrontendEvent({
    level: "ERROR",
    loggerName: "window.onunhandledrejection",
    message: reason?.message || String(reason) || "Unhandled promise rejection",
    errorType: "RUNTIME_ERROR",
    stackTrace: reason?.stack || null,
    pageUrl: window.location.pathname,
  });
});

// Route chunks are content-hashed and fetched on demand (React.lazy). A tab
// left open across a redeploy still has the OLD index.html in memory, so
// navigating to a route it hasn't loaded yet requests a chunk filename that
// no longer exists — nginx's SPA fallback (try_files ... /index.html) then
// serves index.html for that request, which is what "expected a JavaScript
// module but got text/html" actually means. Vite fires this exact event for
// that failure; the fix a stale tab needs is just the current index.html,
// which a reload fetches fresh.
window.addEventListener("vite:preloadError", () => {
  window.location.reload();
});

ReactDOM.createRoot(document.getElementById("root")).render(
  <React.StrictMode>
    <ThemeProvider>
      <ToastProvider>
        <AuthProvider>
          <BrowserRouter>
            <ModalProvider>
              <ReferenceDataGate>
                <App />
              </ReferenceDataGate>
            </ModalProvider>
          </BrowserRouter>
        </AuthProvider>
      </ToastProvider>
    </ThemeProvider>
  </React.StrictMode>
);
