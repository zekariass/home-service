import { describe, expect, it } from "vitest";

import { challengeFailure, normalizeCode, returnPath, secondsUntil, verificationFailure } from "@/features/sign-in/outcome";
import type { ApiProblem } from "@/lib/api/http";

const problem = (status: number | null, extra: Partial<ApiProblem> = {}): ApiProblem => ({
  status,
  type: null,
  correlationId: "0b7c2d3e-example-correlation",
  retryAfterSeconds: null,
  errors: [],
  ...extra,
});

describe("sending a sign-in code", () => {
  it("says the number cannot get codes on 400", () => {
    expect(challengeFailure(problem(400), "0900")).toMatchObject({ error: "phoneRejected", phone: "0900" });
  });

  it("gives the wait in whole minutes on 429, rounded up", () => {
    expect(challengeFailure(problem(429, { retryAfterSeconds: 61 }), "")).toMatchObject({ error: "tooManyCodes", minutes: 2 });
    expect(challengeFailure(problem(429), "")).toMatchObject({ error: "tooManyCodes", minutes: null });
  });

  it("says sign-in is unavailable on 503 or no answer, and gives the reference otherwise", () => {
    expect(challengeFailure(problem(503), "").error).toBe("unavailable");
    expect(challengeFailure(problem(null), "").error).toBe("unavailable");
    expect(challengeFailure(problem(500), "")).toMatchObject({ error: "generic", reference: "0b7c2d3e-example-correlation" });
  });
});

describe("verifying a sign-in code", () => {
  it("says the code did not work on 401, without saying why", () => {
    expect(verificationFailure(problem(401))).toEqual({ kind: "form", state: expect.objectContaining({ error: "codeWrong" }) });
  });

  it("pauses sign-in on 429 (locked out)", () => {
    expect(verificationFailure(problem(429, { retryAfterSeconds: 900 }))).toEqual({ kind: "locked", minutes: 15 });
  });

  it("checks the code's length before sending it", () => {
    expect(normalizeCode("123 456", 6)).toBe("123456");
    expect(normalizeCode("12345", 6)).toBeNull();
    expect(normalizeCode("12345a", 6)).toBeNull();
  });
});

describe("after sign-in", () => {
  it("returns only to a path of this website", () => {
    expect(returnPath("/am/account/addresses", "am")).toBe("/am/account/addresses");
    expect(returnPath("https://evil.example/", "en")).toBe("/en/account");
    expect(returnPath("//evil.example", "en")).toBe("/en/account");
    expect(returnPath("/en/sign-in/code", "en")).toBe("/en/account");
    expect(returnPath(undefined, "am")).toBe("/am/account");
  });

  it("counts the resend wait in whole seconds", () => {
    expect(secondsUntil(10_500, 10_000)).toBe(1);
    expect(secondsUntil(9_000, 10_000)).toBe(0);
  });
});
