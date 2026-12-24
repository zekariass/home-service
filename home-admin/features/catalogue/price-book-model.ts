import type { Schema } from "@home-service/api-client";

import type { InputError, PriceBookContent, PriceRule, PriceTestCase } from "./api";

/*
 * The price book editor's model: the content of a price book version (pricing.yaml
 * AdminPriceBookContent, the price book format version 1) as the fields of a form, every value a
 * string as typed. `modelFromContent` and `contentFromModel` convert between the two; a version
 * read and saved without changes gives the same content back. `contentFromModel` checks only what
 * the contract's schemas say (patterns, required fields, integers); the backend checks the rest
 * (currency exponents, ranges, the rule order, the form's dimensions) and answers with a 422 and
 * each problem's pointer. The console never calculates a price: test cases are priced by the API.
 */

export const RULE_TYPES = ["BASE", "PER_UNIT", "TIERED", "MINIMUM", "SURCHARGE", "DISCOUNT", "ROUNDING", "TAX"] as const;
export type RuleType = (typeof RULE_TYPES)[number];
export const DIMENSION_KINDS = ["COUNT", "CODE", "FLAG", "CODES"] as const;
export type DimensionKind = (typeof DIMENSION_KINDS)[number];
export const ROUNDING_MODES = ["UP", "DOWN", "CEILING", "FLOOR", "HALF_UP", "HALF_DOWN", "HALF_EVEN"] as const;
export const TIER_MODES = ["FLAT", "VOLUME", "GRADUATED"] as const;
export const CONDITIONS = ["URGENT", "SAME_DAY", "PUBLIC_HOLIDAY", "OUT_OF_HOURS"] as const;
export type Condition = (typeof CONDITIONS)[number];
export const DIMENSION_TESTS = ["equals", "in", "includes", "atLeast", "atMost", "between"] as const;
export type DimensionTestKind = (typeof DIMENSION_TESTS)[number];

/** The contract's patterns (pricing.yaml, catalogue.yaml). Technical formats, not business values. */
export const PATTERNS = {
  code: /^[a-z][a-z0-9]*(-[a-z0-9]+)*$/,
  dimensionKey: /^[a-z][a-z0-9_]{0,39}$/,
  language: /^[a-z]{2,3}$/,
  amount: /^[0-9]{1,15}(\.[0-9]{1,4})?$/,
  signedAmount: /^-?[0-9]{1,15}(\.[0-9]{1,4})?$/,
  percent: /^[0-9]{1,3}(\.[0-9]{1,4})?$/,
  integer: /^-?[0-9]{1,9}$/,
  positiveInteger: /^[1-9][0-9]{0,8}$/,
  testCaseName: /^[a-z][a-z0-9]*(-[a-z0-9]+)*$/,
} as const;

export interface LabelDraft {
  readonly language: string;
  readonly text: string;
}

export interface DimensionTestDraft {
  readonly dimension: string;
  readonly test: DimensionTestKind;
  /** The value; for `in` a comma-separated list; for `between` the lower bound. */
  readonly value: string;
  /** The upper bound of `between`. */
  readonly upper: string;
}

export interface RuleDraft {
  readonly type: RuleType;
  readonly code: string;
  readonly labels: readonly LabelDraft[];
  /** BASE, MINIMUM, and SURCHARGE or DISCOUNT by amount. */
  readonly amount: string;
  /** PER_UNIT and TIERED. */
  readonly dimension: string;
  /** PER_UNIT (an amount per unit) and TAX (a percentage). */
  readonly rate: string;
  readonly tierMode: string;
  readonly tiers: readonly { readonly upTo: string; readonly amount: string }[];
  /** SURCHARGE and DISCOUNT: a percentage or a fixed amount, exactly one. */
  readonly adjustBy: "percent" | "amount";
  readonly percent: string;
  readonly increment: string;
  /** ROUNDING (the total's mode) and TAX. */
  readonly mode: string;
  readonly lineMode: string;
  /** TAX: "true" (contained in the price) or "false" (added to it); "" until the maker chooses. */
  readonly inclusive: "" | "true" | "false";
  /** `when`: variant codes, comma separated; conditions; dimension tests. */
  readonly whenVariants: string;
  readonly whenConditions: readonly Condition[];
  readonly whenTests: readonly DimensionTestDraft[];
  /**
   * Whether the saved rule had a `when` object, and in it a `conditions` array, even an empty one:
   * kept as saved, so an unchanged rule gives the same content (and content hash).
   */
  readonly keepWhen: boolean;
  readonly keepWhenConditions: boolean;
}

export interface TestCaseDraft {
  readonly name: string;
  readonly variant: string;
  /** The dimension values the input gives (CODES: comma-separated codes; FLAG: "true" or "false"). */
  readonly dimensions: readonly { readonly key: string; readonly value: string }[];
  readonly conditions: readonly Condition[];
  readonly expectedTotal: string;
  /** Expected lines, each a rule code and a signed amount (a DISCOUNT line is negative). */
  readonly expectedLines: readonly { readonly rule: string; readonly amount: string }[];
  /** Whether the saved case had `input.conditions` and `expected.lines`, even empty: kept as saved. */
  readonly keepConditions: boolean;
  readonly keepLines: boolean;
}

export interface PriceBookDraft {
  readonly currency: string;
  /** Variant codes, comma separated, in order. */
  readonly variants: string;
  readonly dimensions: readonly { readonly key: string; readonly kind: DimensionKind }[];
  readonly rules: readonly RuleDraft[];
  readonly testCases: readonly TestCaseDraft[];
}

export function emptyRule(type: RuleType): RuleDraft {
  return {
    type,
    code: "",
    labels: [{ language: "en", text: "" }],
    amount: "",
    dimension: "",
    rate: "",
    tierMode: "",
    tiers: [{ upTo: "", amount: "" }],
    adjustBy: "percent",
    percent: "",
    increment: "",
    // No rounding mode, tier mode, amount or tax inclusivity is preset: the console has no default
    // (AGENTS.md §6), and whether a tax is contained in the price is a legal question for the maker.
    mode: "",
    lineMode: "",
    inclusive: "",
    whenVariants: "",
    whenConditions: [],
    whenTests: [],
    keepWhen: false,
    keepWhenConditions: false,
  };
}

export function emptyTestCase(variant: string): TestCaseDraft {
  return { name: "", variant, dimensions: [], conditions: [], expectedTotal: "", expectedLines: [], keepConditions: false, keepLines: false };
}

/**
 * The starting content of a service's first price book: its currency and active variants, and one
 * ROUNDING rule (the format requires exactly one) with nothing filled in. Every amount, mode and
 * increment is left for the maker: the console has no default (Design §5.2).
 */
export function blankDraft(currency: string, variants: readonly string[]): PriceBookDraft {
  return {
    currency,
    variants: variants.join(", "),
    dimensions: [],
    rules: [emptyRule("ROUNDING")],
    testCases: [emptyTestCase(variants[0] ?? "")],
  };
}

function list(text: string): string[] {
  return text
    .split(",")
    .map((item) => item.trim())
    .filter((item) => item.length > 0);
}

function valueText(value: unknown): string {
  if (Array.isArray(value)) return value.map(String).join(", ");
  return value === undefined || value === null ? "" : String(value);
}

function labelsFrom(labels: Readonly<Record<string, string>>): LabelDraft[] {
  const entries = Object.entries(labels);
  return [...entries.filter(([language]) => language === "en"), ...entries.filter(([language]) => language !== "en")].map(([language, text]) => ({ language, text }));
}

function testFrom(test: Schema<"AdminPriceDimensionTest">): DimensionTestDraft {
  const base = { dimension: test.dimension, upper: "" };
  if (test.equals !== undefined) return { ...base, test: "equals", value: String(test.equals) };
  if (test.in !== undefined) return { ...base, test: "in", value: test.in.join(", ") };
  if (test.includes !== undefined) return { ...base, test: "includes", value: test.includes };
  if (test.atLeast !== undefined && test.atMost !== undefined) return { ...base, test: "between", value: String(test.atLeast), upper: String(test.atMost) };
  if (test.atLeast !== undefined) return { ...base, test: "atLeast", value: String(test.atLeast) };
  if (test.atMost !== undefined) return { ...base, test: "atMost", value: String(test.atMost) };
  return { ...base, test: "equals", value: "" };
}

function ruleFrom(rule: PriceRule): RuleDraft {
  const draft = { ...emptyRule(rule.type), code: rule.code, labels: labelsFrom(rule.labels) };
  const when = "when" in rule ? rule.when : undefined;
  const withWhen = {
    ...draft,
    whenVariants: when?.variants?.join(", ") ?? "",
    whenConditions: (when?.conditions ?? []) as Condition[],
    whenTests: (when?.dimensions ?? []).map(testFrom),
    keepWhen: when !== undefined,
    keepWhenConditions: when?.conditions !== undefined,
  };
  switch (rule.type) {
    case "BASE":
    case "MINIMUM":
      return { ...withWhen, amount: rule.amount };
    case "PER_UNIT":
      return { ...withWhen, dimension: rule.dimension, rate: rule.rate };
    case "TIERED":
      return { ...withWhen, dimension: rule.dimension, tierMode: rule.mode, tiers: rule.tiers.map((tier) => ({ upTo: valueText(tier.upTo), amount: tier.amount })) };
    case "SURCHARGE":
    case "DISCOUNT":
      return rule.percent !== undefined
        ? { ...withWhen, adjustBy: "percent", percent: rule.percent }
        : { ...withWhen, adjustBy: "amount", amount: rule.amount ?? "" };
    case "ROUNDING":
      return { ...withWhen, increment: rule.increment, mode: rule.mode, lineMode: rule.lineMode };
    case "TAX":
      return { ...withWhen, rate: rule.rate, inclusive: rule.inclusive ? "true" : "false", mode: rule.mode };
  }
}

function testCaseFrom(testCase: PriceTestCase): TestCaseDraft {
  return {
    name: testCase.name,
    variant: testCase.input.variant,
    dimensions: Object.entries(testCase.input.dimensions).map(([key, value]) => ({ key, value: valueText(value) })),
    conditions: (testCase.input.conditions ?? []) as Condition[],
    expectedTotal: testCase.expected.total,
    expectedLines: (testCase.expected.lines ?? []).map((line) => ({ rule: line.rule, amount: line.amount })),
    keepConditions: testCase.input.conditions !== undefined,
    keepLines: testCase.expected.lines !== undefined,
  };
}

export function modelFromContent(content: PriceBookContent): PriceBookDraft {
  return {
    currency: content.currency,
    variants: content.variants.join(", "),
    dimensions: Object.entries(content.dimensions).map(([key, kind]) => ({ key, kind })),
    rules: content.rules.map(ruleFrom),
    testCases: content.testCases.map(testCaseFrom),
  };
}

export type BuildResult = { readonly ok: true; readonly content: PriceBookContent } | { readonly ok: false; readonly errors: readonly InputError[] };

/** The error codes the editor gives (adminCatalogue `fieldError.<code>`), besides the API's own. */
export type EditorErrorCode =
  | "required"
  | "invalid_code"
  | "invalid_key"
  | "invalid_language"
  | "invalid_amount"
  | "invalid_signed_amount"
  | "invalid_percent"
  | "invalid_integer"
  | "invalid_name"
  | "invalid_flag"
  | "duplicate"
  | "english_label_required";

class Collector {
  readonly errors: InputError[] = [];
  add(pointer: string, code: EditorErrorCode): void {
    this.errors.push({ pointer, code });
  }
  /** Checks a required text against a pattern; returns it trimmed. */
  text(pointer: string, value: string, pattern: RegExp, code: EditorErrorCode): string {
    const trimmed = value.trim();
    if (trimmed.length === 0) this.add(pointer, "required");
    else if (!pattern.test(trimmed)) this.add(pointer, code);
    return trimmed;
  }
  integer(pointer: string, value: string, pattern: RegExp = PATTERNS.integer): number {
    const trimmed = value.trim();
    if (!pattern.test(trimmed)) {
      this.add(pointer, trimmed.length === 0 ? "required" : "invalid_integer");
      return 0;
    }
    return Number.parseInt(trimmed, 10);
  }
}

/** A typed dimension value, by the dimension's kind (or by its look when the book does not name it). */
function typedValue(errors: Collector, pointer: string, kind: DimensionKind | undefined, value: string): number | boolean | string | string[] {
  const trimmed = value.trim();
  switch (kind) {
    case "COUNT":
      return errors.integer(pointer, trimmed);
    case "FLAG":
      if (trimmed !== "true" && trimmed !== "false") errors.add(pointer, "invalid_flag");
      return trimmed === "true";
    case "CODES":
      return list(trimmed);
    case "CODE":
      return errors.text(pointer, trimmed, PATTERNS.dimensionKey, "invalid_key");
    default:
      if (trimmed === "true" || trimmed === "false") return trimmed === "true";
      if (PATTERNS.integer.test(trimmed)) return Number.parseInt(trimmed, 10);
      return trimmed;
  }
}

/** TAX `inclusive`: the maker's explicit choice, never a default. */
function inclusiveOf(errors: Collector, pointer: string, value: RuleDraft["inclusive"]): boolean {
  if (value === "") errors.add(pointer, "required");
  return value === "true";
}

function labelsOf(errors: Collector, pointer: string, labels: readonly LabelDraft[]): Schema<"AdminPriceRuleLabels"> {
  // A Map, not an object, so a key such as "constructor" or "__proto__" is only a key.
  const result = new Map<string, string>();
  labels.forEach((label, index) => {
    const language = label.language.trim();
    const text = label.text.trim();
    if (language.length === 0 && text.length === 0) return;
    if (!PATTERNS.language.test(language)) errors.add(`${pointer}/${index}/language`, "invalid_language");
    if (text.length === 0) errors.add(`${pointer}/${language || index}`, "required");
    if (result.has(language)) errors.add(`${pointer}/${language}`, "duplicate");
    result.set(language, text);
  });
  if (!result.has("en")) errors.add(`${pointer}/en`, "english_label_required");
  return Object.fromEntries(result) as Schema<"AdminPriceRuleLabels">;
}

function whenOf(errors: Collector, pointer: string, rule: RuleDraft, kinds: ReadonlyMap<string, DimensionKind>): Schema<"AdminPriceRuleWhen"> | undefined {
  const variants = list(rule.whenVariants);
  variants.forEach((code, index) => {
    if (!PATTERNS.code.test(code)) errors.add(`${pointer}/variants/${index}`, "invalid_code");
  });
  const dimensions = rule.whenTests.map((test, index): Schema<"AdminPriceDimensionTest"> => {
    const at = `${pointer}/dimensions/${index}`;
    const dimension = errors.text(`${at}/dimension`, test.dimension, PATTERNS.dimensionKey, "invalid_key");
    switch (test.test) {
      case "equals": {
        const value = typedValue(errors, `${at}/equals`, kinds.get(dimension), test.value);
        return { dimension, equals: Array.isArray(value) ? value.join(",") : value };
      }
      case "in":
        return { dimension, in: list(test.value) };
      case "includes":
        return { dimension, includes: errors.text(`${at}/includes`, test.value, PATTERNS.dimensionKey, "invalid_key") };
      case "atLeast":
        return { dimension, atLeast: errors.integer(`${at}/atLeast`, test.value) };
      case "atMost":
        return { dimension, atMost: errors.integer(`${at}/atMost`, test.value) };
      case "between":
        return { dimension, atLeast: errors.integer(`${at}/atLeast`, test.value), atMost: errors.integer(`${at}/atMost`, test.upper) };
    }
  });
  const when: { variants?: string[]; conditions?: Condition[]; dimensions?: Schema<"AdminPriceDimensionTest">[] } = {};
  if (variants.length > 0) when.variants = variants;
  if (rule.whenConditions.length > 0 || rule.keepWhenConditions) when.conditions = [...new Set(rule.whenConditions)];
  if (dimensions.length > 0) when.dimensions = dimensions;
  return Object.keys(when).length === 0 && !rule.keepWhen ? undefined : when;
}

function ruleOf(errors: Collector, index: number, rule: RuleDraft, kinds: ReadonlyMap<string, DimensionKind>): PriceRule {
  const pointer = `/rules/${index}`;
  const code = errors.text(`${pointer}/code`, rule.code, PATTERNS.code, "invalid_code");
  const labels = labelsOf(errors, `${pointer}/labels`, rule.labels);
  const amount = (field: string, value: string) => errors.text(`${pointer}/${field}`, value, PATTERNS.amount, "invalid_amount");
  const when = whenOf(errors, `${pointer}/when`, rule, kinds);
  const withWhen = <R extends object>(value: R): R => (when === undefined ? value : { ...value, when });
  switch (rule.type) {
    case "BASE":
    case "MINIMUM":
      return withWhen({ type: rule.type, code, labels, amount: amount("amount", rule.amount) });
    case "PER_UNIT":
      return withWhen({
        type: "PER_UNIT",
        code,
        labels,
        dimension: errors.text(`${pointer}/dimension`, rule.dimension, PATTERNS.dimensionKey, "invalid_key"),
        rate: amount("rate", rule.rate),
      });
    case "TIERED":
      return withWhen({
        type: "TIERED",
        code,
        labels,
        dimension: errors.text(`${pointer}/dimension`, rule.dimension, PATTERNS.dimensionKey, "invalid_key"),
        mode: errors.text(`${pointer}/mode`, rule.tierMode, /^(FLAT|VOLUME|GRADUATED)$/, "required") as "FLAT" | "VOLUME" | "GRADUATED",
        tiers: rule.tiers.map((tier, tierIndex) => {
          const tierAmount = errors.text(`${pointer}/tiers/${tierIndex}/amount`, tier.amount, PATTERNS.amount, "invalid_amount");
          return tier.upTo.trim().length === 0
            ? { amount: tierAmount }
            : { upTo: errors.integer(`${pointer}/tiers/${tierIndex}/upTo`, tier.upTo, PATTERNS.positiveInteger), amount: tierAmount };
        }),
      });
    case "SURCHARGE":
    case "DISCOUNT":
      return withWhen(
        rule.adjustBy === "percent"
          ? { type: rule.type, code, labels, percent: errors.text(`${pointer}/percent`, rule.percent, PATTERNS.percent, "invalid_percent") }
          : { type: rule.type, code, labels, amount: amount("amount", rule.amount) },
      );
    case "ROUNDING":
      return {
        type: "ROUNDING",
        code,
        labels,
        increment: amount("increment", rule.increment),
        mode: errors.text(`${pointer}/mode`, rule.mode, /^(UP|DOWN|CEILING|FLOOR|HALF_UP|HALF_DOWN|HALF_EVEN)$/, "required") as Schema<"PriceRoundingMode">,
        lineMode: errors.text(`${pointer}/lineMode`, rule.lineMode, /^(UP|DOWN|CEILING|FLOOR|HALF_UP|HALF_DOWN|HALF_EVEN)$/, "required") as Schema<"PriceRoundingMode">,
      };
    case "TAX":
      return {
        type: "TAX",
        code,
        labels,
        rate: errors.text(`${pointer}/rate`, rule.rate, PATTERNS.percent, "invalid_percent"),
        inclusive: inclusiveOf(errors, `${pointer}/inclusive`, rule.inclusive),
        mode: errors.text(`${pointer}/mode`, rule.mode, /^(UP|DOWN|CEILING|FLOOR|HALF_UP|HALF_DOWN|HALF_EVEN)$/, "required") as Schema<"PriceRoundingMode">,
      };
  }
}

function testCaseOf(errors: Collector, index: number, testCase: TestCaseDraft, kinds: ReadonlyMap<string, DimensionKind>): PriceTestCase {
  const pointer = `/testCases/${index}`;
  const name = errors.text(`${pointer}/name`, testCase.name, PATTERNS.testCaseName, "invalid_name");
  const variant = errors.text(`${pointer}/input/variant`, testCase.variant, PATTERNS.code, "invalid_code");
  const dimensions = new Map<string, number | boolean | string | string[]>();
  testCase.dimensions.forEach((entry, entryIndex) => {
    const key = errors.text(`${pointer}/input/dimensions/${entryIndex}`, entry.key, PATTERNS.dimensionKey, "invalid_key");
    if (dimensions.has(key)) errors.add(`${pointer}/input/dimensions/${key}`, "duplicate");
    dimensions.set(key, typedValue(errors, `${pointer}/input/dimensions/${key}`, kinds.get(key), entry.value));
  });
  const input: PriceTestCase["input"] = { variant, dimensions: Object.fromEntries(dimensions) };
  if (testCase.conditions.length > 0 || testCase.keepConditions) input.conditions = [...new Set(testCase.conditions)];
  const expected: PriceTestCase["expected"] = {
    total: errors.text(`${pointer}/expected/total`, testCase.expectedTotal, PATTERNS.amount, "invalid_amount"),
  };
  if (testCase.expectedLines.length > 0 || testCase.keepLines) {
    expected.lines = testCase.expectedLines.map((line, lineIndex) => ({
      rule: errors.text(`${pointer}/expected/lines/${lineIndex}/rule`, line.rule, PATTERNS.code, "invalid_code"),
      amount: errors.text(`${pointer}/expected/lines/${lineIndex}/amount`, line.amount, PATTERNS.signedAmount, "invalid_signed_amount"),
    }));
  }
  return { name, input, expected };
}

/** The content the model describes, or every problem found, each with its pointer into the content. */
export function contentFromModel(model: PriceBookDraft): BuildResult {
  const errors = new Collector();
  const variants = list(model.variants);
  if (variants.length === 0) errors.add("/variants", "required");
  variants.forEach((code, index) => {
    if (!PATTERNS.code.test(code)) errors.add(`/variants/${index}`, "invalid_code");
  });
  const dimensions = new Map<string, DimensionKind>();
  model.dimensions.forEach((dimension, index) => {
    const key = errors.text(`/dimensions/${index}`, dimension.key, PATTERNS.dimensionKey, "invalid_key");
    if (dimensions.has(key)) errors.add(`/dimensions/${key}`, "duplicate");
    dimensions.set(key, dimension.kind);
  });
  if (model.rules.length === 0) errors.add("/rules", "required");
  if (model.testCases.length === 0) errors.add("/testCases", "required");
  const rules = model.rules.map((rule, index) => ruleOf(errors, index, rule, dimensions));
  const codes = rules.map((rule) => rule.code);
  codes.forEach((code, index) => {
    if (code.length > 0 && codes.indexOf(code) !== index) errors.add(`/rules/${index}/code`, "duplicate");
  });
  const testCases = model.testCases.map((testCase, index) => testCaseOf(errors, index, testCase, dimensions));
  const names = testCases.map((testCase) => testCase.name);
  names.forEach((name, index) => {
    if (name.length > 0 && names.indexOf(name) !== index) errors.add(`/testCases/${index}/name`, "duplicate");
  });
  if (errors.errors.length > 0) return { ok: false, errors: errors.errors };
  return { ok: true, content: { currency: model.currency, variants, dimensions: Object.fromEntries(dimensions), rules, testCases } };
}
