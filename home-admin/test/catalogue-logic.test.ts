import { describe, expect, it } from "vitest";

import { catalogueAbilities, decisionBlock, PERMISSIONS, priceBookActions, type Viewer } from "@/features/catalogue/access";
import { problemFrom } from "@/features/catalogue/api";
import { diffContent } from "@/features/catalogue/diff";
import { madeVersionIds, rememberMadeVersion } from "@/features/catalogue/made-versions";
import { formatDecimal, formatMoney } from "@/features/catalogue/money";
import { failedOutcome, IDLE, invalidFormOutcome, planAttempt, retryOwed, type ActionOutcome, type Attempt } from "@/features/catalogue/outcome";
import { isRetryable, problemKind } from "@/features/catalogue/problems";
import { formatInstant, localTimeToUtc, zonedLocalToUtc } from "@/features/catalogue/time";

import { content, inEffect, MAKER_ID, pending, testRun, V1_ID, V2_ID, version } from "./catalogue-fixtures";

const URN = "urn:home-service:problem:";

describe("Money display", () => {
  it("shows the API's decimal string exactly, grouped, with the currency", () => {
    expect(formatMoney("en", { amount: "7200.00", currency: "ETB" })).toBe("ETB 7,200.00");
    expect(formatMoney("en", { amount: "85000", currency: "UGX" })).toBe("UGX 85,000");
  });

  it("never goes through floating point: digits beyond double precision stay as sent", () => {
    // 2^53 + 1 cannot be represented as a double; Number would print ...992.
    expect(formatDecimal("en", "9007199254740993.10")).toBe("9,007,199,254,740,993.10");
    expect(formatDecimal("en", "0.10")).toBe("0.10");
  });

  it("keeps a negative (discount) amount's sign, also for zero", () => {
    expect(formatMoney("en", { amount: "-500.00", currency: "ETB" })).toBe("ETB -500.00");
    expect(formatDecimal("en", "-0.00")).toBe("-0.00");
  });

  it("does not add or drop decimals", () => {
    expect(formatDecimal("en", "14.9985")).toBe("14.9985");
    expect(formatDecimal("en", "15")).toBe("15");
  });

  it("shows text that is not a decimal as it came", () => {
    expect(formatDecimal("en", "1e3")).toBe("1e3");
  });
});

describe("Problem mapping", () => {
  const cases: [number, string | undefined, string][] = [
    [409, `${URN}concurrent-change`, "concurrentChange"],
    [409, `${URN}config-version-state-conflict`, "stateConflict"],
    [409, `${URN}config-version-conflict`, "openVersion"],
    [409, `${URN}price-test-run-changed`, "testRunChanged"],
    [409, `${URN}price-submission-changed`, "submissionChanged"],
    [409, `${URN}idempotency-request-in-progress`, "requestInProgress"],
    [409, "about:blank", "conflict"],
    [422, `${URN}price-test-cases-failed`, "testCasesFailed"],
    [422, `${URN}effective-time-passed`, "effectiveTimePassed"],
    [422, `${URN}idempotency-key-reused`, "idempotencyKeyReused"],
    [422, "about:blank", "unprocessable"],
    [400, undefined, "badRequest"],
    [401, `${URN}step-up-required`, "stepUpRequired"],
    [401, undefined, "unauthorized"],
    [403, undefined, "forbidden"],
    [404, undefined, "notFound"],
    [429, undefined, "tooManyRequests"],
    [500, undefined, "unavailable"],
    [503, undefined, "unavailable"],
  ];

  it.each(cases)("maps %i %s to %s", (status, type, kind) => {
    expect(problemKind(problemFrom(status, type === undefined ? {} : { type, status }))).toBe(kind);
  });

  it("maps a 422 with errors to invalid input and keeps the pointers", () => {
    const problem = problemFrom(422, { type: "about:blank", status: 422, errors: [{ pointer: "/content/rules/0/amount", code: "invalid_amount" }] });
    expect(problemKind(problem)).toBe("invalidInput");
    expect(problem.errors).toEqual([{ pointer: "/content/rules/0/amount", code: "invalid_amount" }]);
  });

  it("keeps the test run of price-test-cases-failed", () => {
    const run = testRun("CHANGED");
    const problem = problemFrom(422, { type: `${URN}price-test-cases-failed`, status: 422, testRun: run });
    expect(problem.testRun?.fingerprint).toBe(run.fingerprint);
  });

  it("ignores a test run that does not have the contract's shape", () => {
    const run = testRun("CHANGED");
    const type = `${URN}price-test-cases-failed`;
    const broken = [
      { ...run, fingerprint: "not-a-fingerprint" },
      { ...run, results: [{ ...run.results[0], expectedTotal: 650 }] },
      { ...run, results: [{ ...run.results[0], outcome: "MAYBE" }] },
      { ...run, results: [{ ...run.results[0], computed: { total: { amount: "650.00", currency: "ETB" }, lines: [{ rule: "visit" }] } }] },
      { results: [] },
      "a run",
    ];
    for (const testRun of broken) expect(problemFrom(422, { type, status: 422, testRun }).testRun).toBeNull();
  });

  it("treats an unreachable API as unavailable", () => {
    expect(problemKind(problemFrom(null, null))).toBe("unavailable");
  });

  it("allows an unchanged retry only when the action may not have run", () => {
    expect(isRetryable(problemFrom(null, null))).toBe(true);
    expect(isRetryable(problemFrom(503, {}))).toBe(true);
    expect(isRetryable(problemFrom(429, {}))).toBe(true);
    expect(isRetryable(problemFrom(409, { type: `${URN}idempotency-request-in-progress` }))).toBe(true);
    expect(isRetryable(problemFrom(409, { type: `${URN}concurrent-change` }))).toBe(false);
    expect(isRetryable(problemFrom(422, { type: `${URN}price-test-cases-failed` }))).toBe(false);
    expect(isRetryable(problemFrom(403, {}))).toBe(false);
  });
});

describe("Idempotency key per user action", () => {
  const generate = () => "new-key-0000000000000002";
  const sent: Attempt = { key: "key-0000000000000000001", fields: [["note", "Visit up (illustrative)"]] };
  const edited: Attempt["fields"] = [["note", "Edited after the failure"]];
  const failed = (status: number | null, type?: string, attempt: string | null = sent.key): ActionOutcome =>
    failedOutcome({ ok: false, problem: problemFrom(status, type === undefined ? null : { type }), correlationId: null }, attempt);

  it("gives the first attempt a new key and the values submitted", () => {
    expect(planAttempt(null, IDLE, edited, generate)).toEqual({ key: generate(), fields: edited });
  });

  it("repeats the attempt exactly, same key and same values, while its outcome is unknown", () => {
    for (const outcome of [failed(null), failed(502), failed(429), failed(409, `${URN}idempotency-request-in-progress`)]) {
      expect(retryOwed(sent, outcome)).toBe(true);
      expect(planAttempt(sent, outcome, edited, generate)).toBe(sent);
    }
  });

  it("starts a new action with a new key and the new values after a final answer", () => {
    for (const outcome of [
      { status: "done", attempt: sent.key } as const,
      failed(409, `${URN}concurrent-change`),
      failed(422, `${URN}idempotency-key-reused`),
      invalidFormOutcome(sent.key),
    ]) {
      expect(retryOwed(sent, outcome)).toBe(false);
      expect(planAttempt(sent, outcome, edited, generate)).toEqual({ key: generate(), fields: edited });
    }
  });

  it("owes no retry for an answer to another attempt, or to one never sent", () => {
    expect(retryOwed(sent, failed(null, undefined, "other-000000000000000"))).toBe(false);
    expect(retryOwed(sent, failed(null, undefined, null))).toBe(false);
    expect(retryOwed(null, failed(null))).toBe(false);
  });
});

describe("Permissions", () => {
  it("never lets a manage permission imply the view permission", () => {
    const abilities = catalogueAbilities([PERMISSIONS.managePriceBooks, PERMISSIONS.approvePriceBooks, PERMISSIONS.manageForms, PERMISSIONS.publishForms]);
    expect(abilities).toEqual({
      viewServices: false,
      manageForms: false,
      publishForms: false,
      viewPriceBooks: false,
      managePriceBooks: false,
      approvePriceBooks: false,
    });
  });

  it("gives each ability with its view permission", () => {
    const abilities = catalogueAbilities([PERMISSIONS.viewServices, PERMISSIONS.viewPriceBooks, PERMISSIONS.approvePriceBooks]);
    expect(abilities.viewServices && abilities.viewPriceBooks && abilities.approvePriceBooks).toBe(true);
    expect(abilities.managePriceBooks).toBe(false);
  });
});

describe("Maker-checker", () => {
  const checker: Viewer = { permissions: [PERMISSIONS.viewPriceBooks, PERMISSIONS.approvePriceBooks], staffId: null, madeVersionIds: [] };

  it("offers the decision to a checker who did not make the version", () => {
    expect(decisionBlock(pending, checker)).toBeNull();
  });

  it("blocks the version's creator or editor (made here)", () => {
    expect(decisionBlock(pending, { ...checker, madeVersionIds: [V2_ID] })).toBe("maker");
  });

  it("blocks the submitter named by the approval", () => {
    expect(decisionBlock(pending, { ...checker, staffId: MAKER_ID })).toBe("maker");
  });

  it("blocks without the approve permission, and for a version not awaiting approval", () => {
    expect(decisionBlock(pending, { ...checker, permissions: [PERMISSIONS.approvePriceBooks] })).toBe("noPermission");
    expect(decisionBlock(version(), checker)).toBe("notPending");
  });

  it("offers withdraw and review while pending, cancel only for a scheduled version", () => {
    const now = new Date("2027-01-25T00:00:00Z");
    expect(priceBookActions(pending, now)).toMatchObject({ withdraw: true, review: true, submit: false, cancel: false });
    expect(priceBookActions(version(), now)).toMatchObject({ edit: true, submit: true, discard: true, withdraw: false });
    expect(priceBookActions({ status: "PUBLISHED", inEffect: false, effectiveFrom: "2027-02-01T00:00:00Z" }, now).cancel).toBe(true);
    expect(priceBookActions(inEffect, now).cancel).toBe(false);
    expect(priceBookActions({ status: "PUBLISHED", inEffect: false, effectiveFrom: "2027-01-01T00:00:00Z" }, now).cancel).toBe(false);
  });
});

describe("Made-versions cookie", () => {
  it("remembers versions per staff member, most recent first, without duplicates", () => {
    let value = rememberMadeVersion(undefined, "development:Test Maker", V1_ID);
    value = rememberMadeVersion(value, "development:Test Maker", V2_ID);
    value = rememberMadeVersion(value, "development:Test Maker", V1_ID);
    expect(madeVersionIds(value, "development:Test Maker")).toEqual([V1_ID, V2_ID]);
  });

  it("does not apply another staff member's list, and ignores a tampered cookie", () => {
    const value = rememberMadeVersion(undefined, "development:Test Maker", V1_ID);
    expect(madeVersionIds(value, "development:Test Checker")).toEqual([]);
    expect(madeVersionIds("not json", "development:Test Maker")).toEqual([]);
    expect(madeVersionIds(JSON.stringify({ by: "development:Test Maker", ids: ["<script>", V2_ID] }), "development:Test Maker")).toEqual([V2_ID]);
  });
});

describe("Time", () => {
  it("reads a typed time in the market's zone", () => {
    expect(zonedLocalToUtc("2027-02-01T09:00", "Africa/Addis_Ababa")).toBe("2027-02-01T06:00:00Z");
    expect(zonedLocalToUtc("2027-02-01T09:00", "Africa/Kampala")).toBe("2027-02-01T06:00:00Z");
    expect(zonedLocalToUtc("2027-02-01T09:00", "UTC")).toBe("2027-02-01T09:00:00Z");
  });

  it("reads a time just after a daylight-saving gap with the offset in effect then", () => {
    // 03:30 EDT (UTC-4). Taking the offset at the wall clock read as UTC (EST) would give 08:30Z.
    expect(zonedLocalToUtc("2026-03-08T03:30", "America/New_York")).toBe("2026-03-08T07:30:00Z");
    expect(zonedLocalToUtc("2026-03-08T01:30", "America/New_York")).toBe("2026-03-08T06:30:00Z");
  });

  it("refuses a time that a daylight-saving change skips", () => {
    expect(localTimeToUtc("2026-03-08T02:30", "America/New_York")).toEqual({ ok: false, problem: "nonexistent" });
    expect(localTimeToUtc("2027-03-28T02:30", "Europe/Berlin")).toEqual({ ok: false, problem: "nonexistent" });
  });

  it("refuses a time that occurs twice when the clocks go back", () => {
    expect(localTimeToUtc("2026-11-01T01:30", "America/New_York")).toEqual({ ok: false, problem: "ambiguous" });
    expect(localTimeToUtc("2026-10-25T02:30", "Europe/Berlin")).toEqual({ ok: false, problem: "ambiguous" });
    expect(zonedLocalToUtc("2026-10-25T03:30", "Europe/Berlin")).toBe("2026-10-25T02:30:00Z");
  });

  it("refuses text that is not a time, strictly", () => {
    for (const text of ["tomorrow", "2027-00-10T09:00", "2027-13-10T09:00", "2027-02-29T09:00", "2027-04-31T09:00", "0099-01-01T09:00", "0000-01-01T09:00", "2027-02-01T24:00", "2027-02-01T09:60"]) {
      expect(localTimeToUtc(text, "UTC"), text).toEqual({ ok: false, problem: "invalid" });
    }
    expect(zonedLocalToUtc("2028-02-29T09:00", "UTC")).toBe("2028-02-29T09:00:00Z");
    expect(zonedLocalToUtc("0100-01-01T00:00", "UTC")).toBe("0100-01-01T00:00:00Z");
  });

  it("shows an instant in the market's zone, naming it", () => {
    expect(formatInstant("en", "2027-02-01T06:00:00Z", "Africa/Addis_Ababa")).toBe("Feb 1, 2027, 09:00 (Africa/Addis_Ababa)");
  });
});

describe("Comparison with the superseded version", () => {
  it("lists changed, added and removed rules by code", () => {
    const before = content("300.00", "600.00");
    const after = { ...content("350.00", "650.00"), variants: ["regular"] };
    after.rules = [...after.rules.filter((rule) => rule.code !== "rounding"), { type: "MINIMUM", code: "minimum", labels: { en: "Minimum (illustrative)" }, amount: "500.00" }];
    const diff = diffContent(before, after);
    expect(Object.fromEntries(diff.rules.map((rule) => [rule.code, rule.change]))).toEqual({ visit: "changed", bedrooms: "unchanged", rounding: "removed", minimum: "added" });
    expect(diff.variantsRemoved).toEqual(["deep"]);
  });
});
