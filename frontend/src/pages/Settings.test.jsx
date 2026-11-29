import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";

const get = vi.fn();
const post = vi.fn();
vi.mock("../lib/api.js", () => ({
  api: {
    get: (...a) => get(...a),
    post: (...a) => post(...a),
  },
  unwrap: (r) => (r && r.data !== undefined ? r.data : r),
}));

const mockToast = vi.fn();
vi.mock("../state/ToastContext.jsx", () => ({
  useToast: () => mockToast,
}));

import Settings from "./Settings.jsx";

describe("Settings Page", () => {
  beforeEach(() => {
    localStorage.clear();
    get.mockReset();
    post.mockReset();
    mockToast.mockReset();
  });

  it("loads without throwing an error toast when backend endpoint is not migrated", async () => {
    get.mockRejectedValue(new Error("ENDPOINT_NOT_MIGRATED"));

    render(<Settings />);

    expect(await screen.findByText("Han Careers Portal Settings")).toBeInTheDocument();
    expect(screen.getByText("LinkedIn Apply Connect")).toBeInTheDocument();
    // No error toast on mount
    expect(mockToast).not.toHaveBeenCalled();
  });

  it("allows updating settings and saving successfully", async () => {
    get.mockRejectedValue(new Error("ENDPOINT_NOT_MIGRATED"));
    post.mockRejectedValue(new Error("ENDPOINT_NOT_MIGRATED")); // server offline/unmigrated

    render(<Settings />);

    expect(await screen.findByText("Han Careers Portal Settings")).toBeInTheDocument();

    const input = screen.getByPlaceholderText("e.g. https://careers.yourcompany.com/careers");
    fireEvent.change(input, { target: { value: "https://careers.example.com" } });

    const saveButton = screen.getByRole("button", { name: /save settings/i });
    fireEvent.click(saveButton);

    await waitFor(() => {
      expect(mockToast).toHaveBeenCalledWith("Settings saved successfully");
    });

    // Check localStorage persistence
    const saved = JSON.parse(localStorage.getItem("ats_portal_settings") || "{}");
    expect(saved.careers_url).toBe("https://careers.example.com");
  });
});
