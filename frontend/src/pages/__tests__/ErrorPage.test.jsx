import React from "react";
import { describe, it, expect, vi } from "vitest";
import { render, screen, fireEvent } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import ErrorPage from "../ErrorPage.jsx";
import ErrorBoundary from "../../components/ErrorBoundary.jsx";

function ProblemChild({ shouldThrow }) {
  if (shouldThrow) {
    throw new Error("Simulated component render explosion");
  }
  return <div>Normal Content</div>;
}

describe("ErrorPage component", () => {
  it("renders 404 page by default with back and dashboard actions", () => {
    render(
      <MemoryRouter>
        <ErrorPage type="404" />
      </MemoryRouter>
    );

    expect(screen.getByText("404 Not Found")).toBeInTheDocument();
    expect(screen.getByText("Page Not Found")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Back to Dashboard/i })).toBeInTheDocument();
  });

  it("renders 502 Bad Gateway with diagnostic advice and retry button", () => {
    const onRetry = vi.fn();
    render(
      <MemoryRouter>
        <ErrorPage
          type="502"
          message="Candidate Service returned 503"
          onRetry={onRetry}
        />
      </MemoryRouter>
    );

    expect(screen.getByText("502 Bad Gateway")).toBeInTheDocument();
    expect(screen.getByText("Upstream Service Unavailable")).toBeInTheDocument();
    expect(screen.getByText("Candidate Service returned 503")).toBeInTheDocument();
    expect(screen.getByText(/Troubleshooting Guidance/i)).toBeInTheDocument();

    const retryBtn = screen.getByRole("button", { name: /Try Again/i });
    fireEvent.click(retryBtn);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("renders 403 Forbidden with permissions guidance", () => {
    render(
      <MemoryRouter>
        <ErrorPage type="403" />
      </MemoryRouter>
    );

    expect(screen.getByText("403 Forbidden")).toBeInTheDocument();
    expect(screen.getByText("Access Restricted")).toBeInTheDocument();
  });

  it("renders technical diagnostic details fold when details are provided", () => {
    render(
      <MemoryRouter>
        <ErrorPage
          type="500"
          details="Error: DB connection timed out at pool.getConnection"
        />
      </MemoryRouter>
    );

    const toggle = screen.getByText(/Show technical diagnostic details/i);
    expect(toggle).toBeInTheDocument();
    fireEvent.click(toggle);

    expect(screen.getByText(/DB connection timed out at pool\.getConnection/i)).toBeInTheDocument();
  });
});

describe("ErrorBoundary component", () => {
  it("catches uncaught child render errors and displays ErrorPage instead of crashing", () => {
    // Suppress React's error log in console for intentional test throw
    const spy = vi.spyOn(console, "error").mockImplementation(() => {});

    render(
      <MemoryRouter>
        <ErrorBoundary>
          <ProblemChild shouldThrow={true} />
        </ErrorBoundary>
      </MemoryRouter>
    );

    expect(screen.getByText("Application View Error")).toBeInTheDocument();
    expect(screen.getByText(/Simulated component render explosion/i)).toBeInTheDocument();

    spy.mockRestore();
  });
});

