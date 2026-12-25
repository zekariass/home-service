import { describe, expect, it } from "vitest";

import { needsStepUp, profileChanges, settingsWriteFailure, stepUpFailure } from "@/features/settings/outcome";
import type { ApiProblem } from "@/lib/api/http";

const profile = { firstName: "Example", lastName: "Customer", email: undefined, lockVersion: 3 };
const problem = (status: number, extra: Partial<ApiProblem> = {}): ApiProblem => ({ status, type: null, correlationId: "c-1", retryAfterSeconds: null, errors: [], ...extra });

describe("profile changes", () => {
  it("sends only what changed, with the lockVersion read", () => {
    expect(profileChanges(profile, { firstName: "Example", lastName: "Customer", email: "" }).changes).toBeNull();
    expect(profileChanges(profile, { firstName: " Sample ", lastName: "Customer", email: "" }).changes).toEqual({ lockVersion: 3, firstName: "Sample" });
  });

  it("clears an emptied last name or email with null, and sends a new email (which needs a step-up)", () => {
    expect(profileChanges({ ...profile, email: "old@example.com" }, { firstName: "Example", lastName: "", email: "" }).changes).toEqual({
      lockVersion: 3,
      lastName: null,
      email: null,
    });
    expect(profileChanges(profile, { firstName: "Example", lastName: "Customer", email: "new@example.com" }).changes).toEqual({ lockVersion: 3, email: "new@example.com" });
  });

  it("requires a first name and a valid email", () => {
    expect(profileChanges(profile, { firstName: " ", lastName: "", email: "not-an-email" }).fieldErrors).toEqual({ firstName: "firstNameRequired", email: "emailInvalid" });
    expect(profileChanges(profile, { firstName: "x".repeat(101), lastName: "", email: "" }).fieldErrors).toEqual({ firstName: "tooLong" });
  });
});

describe("step-up", () => {
  it("recognises identity's step-up-required answer, and only that 401", () => {
    expect(needsStepUp(problem(401, { type: "urn:home-service:problem:step-up-required" }))).toBe(true);
    expect(needsStepUp(problem(401))).toBe(false);
    expect(needsStepUp(problem(403, { type: "urn:home-service:problem:step-up-required" }))).toBe(false);
  });

  it("keeps the prompt after a wrong code, and pauses after too many", () => {
    const prompt = { challengeId: "01941f6c-9b00-7d4e-8f5a-6b7c8d9e0f1a", codeLength: 6 };
    expect(stepUpFailure(problem(401), prompt, {})).toMatchObject({ stepUp: prompt, stepUpError: "codeWrong" });
    expect(stepUpFailure(problem(429, { retryAfterSeconds: 300 }), prompt, {})).toMatchObject({ stepUp: null, error: "stepUpLocked", minutes: 5 });
  });

  it("maps write failures", () => {
    expect(settingsWriteFailure(problem(409, { type: "urn:home-service:problem:customer-state-conflict" }), {}).error).toBe("alreadyOpen");
    expect(settingsWriteFailure(problem(409, { type: "urn:home-service:problem:concurrent-change" }), {}).error).toBe("conflict");
    expect(settingsWriteFailure(problem(401), {}).error).toBe("sessionEnded");
  });
});

describe("the reference in the settings page's address", () => {
  it("is shown only when it is a reference (booking.yaml Reference)", async () => {
    const { settingsReference } = await import("@/features/settings/SettingsView");
    expect(settingsReference("DR-7K3M-9QXC")).toBe("DR-7K3M-9QXC");
    for (const value of ["dr-7k3m-9qxc", "DR-7K3M-9QXC-1", "DR-7K3M", "<script>", "DR-7K3M-9QX", "", ["DR-7K3M-9QXC"], undefined]) {
      expect(settingsReference(value)).toBeNull();
    }
  });
});
