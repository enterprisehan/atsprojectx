import { describe, it, expect } from "vitest";
import { fmtDateTimeIST, fmtTimeIST } from "./format.js";

// The conversion uses an explicit Asia/Kolkata zone, so the result must not depend
// on the zone of the machine running the test (CI is usually UTC).
describe("fmtDateTimeIST", () => {
  it("converts a UTC instant to IST (+05:30)", () => {
    expect(fmtDateTimeIST("2026-11-18T03:44:05Z")).toBe("2026-11-18 09:14 IST");
    expect(fmtDateTimeIST("2026-11-18T03:44:05.123456Z", { seconds: true })).toBe("2026-11-18 09:14:05 IST");
  });

  it("rolls over to the next IST day after 18:30 UTC", () => {
    expect(fmtDateTimeIST("2026-11-17T18:30:00Z")).toBe("2026-11-18 00:00 IST");
  });

  it("converts any explicit offset, not only Z", () => {
    expect(fmtDateTimeIST("2026-11-18T09:14:05+05:30")).toBe("2026-11-18 09:14 IST");
    expect(fmtDateTimeIST("2026-11-17T22:44:05-05:00")).toBe("2026-11-18 09:14 IST");
  });

  it("shows a zone-less server local time as written (no double shift)", () => {
    expect(fmtDateTimeIST("2026-11-18T09:14:05")).toBe("2026-11-18 09:14 IST");
    expect(fmtDateTimeIST("2026-11-18T09:14:05", { seconds: true })).toBe("2026-11-18 09:14:05 IST");
  });

  it("returns empty for no value and the input for unparseable text", () => {
    expect(fmtDateTimeIST(null)).toBe("");
    expect(fmtDateTimeIST("")).toBe("");
    expect(fmtDateTimeIST("not a date")).toBe("not a date");
  });
});

describe("fmtTimeIST", () => {
  it("formats a Date's time in IST", () => {
    expect(fmtTimeIST(new Date("2026-11-18T03:44:05Z"))).toBe("09:14:05 IST");
  });

  it("returns empty for an invalid date", () => {
    expect(fmtTimeIST(new Date("x"))).toBe("");
    expect(fmtTimeIST(null)).toBe("");
  });
});
