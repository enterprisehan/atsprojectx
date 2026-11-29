import "@testing-library/jest-dom/vitest";
import { beforeEach } from "vitest";
import { setReferenceForTests } from "../lib/referenceData.js";
import { REFERENCE_FIXTURE } from "./referenceFixture.js";

// The app loads workflow reference data (employment types, work modes) from
// Job Service once at start-up (main.jsx); tests get the same shape up front.
beforeEach(() => setReferenceForTests(REFERENCE_FIXTURE));
