import React from "react";
import ErrorPage from "../pages/ErrorPage.jsx";
import { logFrontendEvent } from "../lib/logger.js";

export class ErrorBoundary extends React.Component {
  constructor(props) {
    super(props);
    this.state = { hasError: false, error: null, errorInfo: null };
  }

  static getDerivedStateFromError(error) {
    return { hasError: true, error };
  }

  componentDidCatch(error, errorInfo) {
    this.setState({ errorInfo });
    console.error("Uncaught application error in ErrorBoundary:", error, errorInfo);

    logFrontendEvent({
      level: "ERROR",
      loggerName: "React.ErrorBoundary",
      message: error?.message || "Uncaught application error in ErrorBoundary",
      errorType: "RUNTIME_ERROR",
      stackTrace: error?.stack || null,
      componentStack: errorInfo?.componentStack || null,
      pageUrl: typeof window !== "undefined" ? window.location.pathname : null,
    });
  }

  handleRetry = () => {
    this.setState({ hasError: false, error: null, errorInfo: null });
    if (this.props.onReset) {
      this.props.onReset();
    } else {
      window.location.reload();
    }
  };

  render() {
    if (this.state.hasError) {
      if (this.props.fallback) {
        return this.props.fallback(this.state.error, this.handleRetry);
      }
      return (
        <ErrorPage
          type="500"
          title="Application View Error"
          message={this.state.error?.message || "An unexpected error interrupted this view."}
          details={this.state.error?.stack || (this.state.errorInfo?.componentStack ?? "")}
          onRetry={this.handleRetry}
        />
      );
    }
    return this.props.children;
  }
}

export default ErrorBoundary;

