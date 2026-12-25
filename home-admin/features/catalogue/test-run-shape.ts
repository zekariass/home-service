import type { PriceTestRun } from "./api";

/*
 * A check of a test run's shape (pricing.yaml AdminPriceTestRun) before the console renders one it
 * found in a problem body (422 price-test-cases-failed): every field the views read, with its type.
 * A body that does not match is treated as having no test run, so a malformed or unexpected
 * problem never breaks the page.
 */

type Unknown = Readonly<Record<string, unknown>>;

const OUTCOMES = new Set(["PASSED", "CHANGED", "NOT_PRICED", "REMOVED", "INPUT_CHANGED"]);
const FINGERPRINT = /^[0-9a-f]{64}$/;

const isRecord = (value: unknown): value is Unknown => typeof value === "object" && value !== null && !Array.isArray(value);
const isString = (value: unknown): value is string => typeof value === "string";
const optional = (value: unknown, check: (value: unknown) => boolean) => value === undefined || check(value);
const everyOf = (value: unknown, check: (item: unknown) => boolean) => Array.isArray(value) && value.every(check);

const isRef = (value: unknown) => isRecord(value) && isString(value.key) && Number.isInteger(value.version);
const isMoney = (value: unknown) => isRecord(value) && isString(value.amount) && isString(value.currency);
const isLabel = (value: unknown) => isRecord(value) && isString(value.language) && isString(value.name);

const isLine = (value: unknown) =>
  isRecord(value) &&
  isString(value.rule) &&
  isString(value.type) &&
  everyOf(value.labels, isLabel) &&
  isMoney(value.amount) &&
  typeof value.informational === "boolean" &&
  optional(value.quantity, Number.isInteger) &&
  optional(value.unitAmount, isMoney);

const isQuote = (value: unknown) => isRecord(value) && isMoney(value.total) && everyOf(value.lines, isLine);

const isResult = (value: unknown) =>
  isRecord(value) &&
  isRef(value.definedIn) &&
  isString(value.name) &&
  isString(value.outcome) &&
  OUTCOMES.has(value.outcome) &&
  isMoney(value.expectedTotal) &&
  optional(value.computed, isQuote) &&
  optional(value.problem, isString);

export function isTestRun(value: unknown): value is PriceTestRun {
  return (
    isRecord(value) &&
    isRef(value.tested) &&
    isString(value.contentHash) &&
    optional(value.supersedes, isRef) &&
    isString(value.fingerprint) &&
    FINGERPRINT.test(value.fingerprint) &&
    typeof value.passed === "boolean" &&
    typeof value.ownTestCasesPassed === "boolean" &&
    isString(value.summary) &&
    everyOf(value.results, isResult)
  );
}
