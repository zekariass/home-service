import { describe, expect, it } from "vitest";

import type { PriceBookContent } from "@/features/catalogue/api";
import { blankDraft, contentFromModel, emptyRule, modelFromContent, type PriceBookDraft } from "@/features/catalogue/price-book-model";

import { content } from "./catalogue-fixtures";

// Every rule schema of pricing.yaml (AdminPriceRule: fixed amount, per unit, tiered, adjustment,
// rounding, tax), with conditions and dimension tests. Illustrative amounts.
const everyRule: PriceBookContent = {
  currency: "ETB",
  variants: ["regular", "deep"],
  dimensions: { bedrooms: "COUNT", size: "CODE", pets: "FLAG", extras: "CODES" },
  rules: [
    { type: "BASE", code: "visit", labels: { en: "Visit (illustrative)", am: "ጉብኝት" }, amount: "350.00" },
    { type: "PER_UNIT", code: "bedrooms", labels: { en: "Per bedroom" }, dimension: "bedrooms", rate: "150.00", when: { variants: ["deep"] } },
    {
      type: "TIERED",
      code: "size",
      labels: { en: "Size" },
      dimension: "bedrooms",
      mode: "GRADUATED",
      tiers: [
        { upTo: 2, amount: "100.00" },
        { amount: "80.00" },
      ],
    },
    { type: "MINIMUM", code: "minimum", labels: { en: "Minimum" }, amount: "500.00" },
    {
      type: "SURCHARGE",
      code: "holiday",
      labels: { en: "Holiday" },
      percent: "25",
      when: { conditions: ["PUBLIC_HOLIDAY"], dimensions: [{ dimension: "bedrooms", atLeast: 2, atMost: 4 }, { dimension: "pets", equals: true }] },
    },
    { type: "DISCOUNT", code: "welcome", labels: { en: "Welcome" }, amount: "50.00", when: { dimensions: [{ dimension: "extras", includes: "oven" }, { dimension: "size", in: ["small", "medium"] }] } },
    { type: "ROUNDING", code: "rounding", labels: { en: "Rounding" }, increment: "1", mode: "HALF_UP", lineMode: "HALF_EVEN" },
    { type: "TAX", code: "vat", labels: { en: "VAT" }, rate: "15", inclusive: false, mode: "HALF_UP" },
  ],
  testCases: [
    {
      name: "deep-holiday",
      input: { variant: "deep", dimensions: { bedrooms: 3, size: "small", pets: true, extras: ["oven", "fridge"] }, conditions: ["PUBLIC_HOLIDAY"] },
      expected: { total: "1000.00", lines: [{ rule: "welcome", amount: "-50.00" }] },
    },
  ],
};

function build(model: PriceBookDraft) {
  const result = contentFromModel(model);
  if (!result.ok) throw new Error(JSON.stringify(result.errors));
  return result.content;
}

describe("Price book editor model", () => {
  it("round-trips the contract's example", () => {
    const example = content("350.00", "600.00");
    expect(build(modelFromContent(example))).toEqual(example);
  });

  it("round-trips every rule schema, condition and dimension test, keeping signed expected lines", () => {
    expect(build(modelFromContent(everyRule))).toEqual(everyRule);
  });

  it("keeps amounts as the strings typed, never as numbers", () => {
    const model = modelFromContent(content("350.10", "650.10"));
    const built = build(model);
    expect(built.rules[0]).toMatchObject({ amount: "350.10" });
    expect(built.testCases[0].expected.total).toBe("650.10");
  });

  it("starts a new book with the market's currency, the service's variants and no invented values", () => {
    const draft = blankDraft("ETB", ["regular"]);
    expect(draft.currency).toBe("ETB");
    expect(draft.variants).toBe("regular");
    expect(draft.rules).toHaveLength(1);
    expect(draft.rules[0]).toMatchObject({ type: "ROUNDING", increment: "", mode: "", lineMode: "" });
    expect(emptyRule("TIERED").tierMode).toBe("");
  });

  it("refuses a book whose rounding the maker did not choose", () => {
    const result = contentFromModel(blankDraft("ETB", ["regular"]));
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.errors).toEqual(expect.arrayContaining([expect.objectContaining({ pointer: "/rules/0/mode", code: "required" })]));
  });

  it("reports each invalid value with its pointer", () => {
    const model = modelFromContent(everyRule);
    const broken: PriceBookDraft = {
      ...model,
      rules: [{ ...model.rules[0], amount: "35O.00" }, { ...model.rules[1], code: "Bedrooms" }, ...model.rules.slice(2)],
      testCases: [{ ...model.testCases[0], expectedLines: [{ rule: "welcome", amount: "minus 50" }] }],
    };
    const result = contentFromModel(broken);
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.errors).toEqual(
      expect.arrayContaining([
        { pointer: "/rules/0/amount", code: "invalid_amount" },
        { pointer: "/rules/1/code", code: "invalid_code" },
        { pointer: "/testCases/0/expected/lines/0/amount", code: "invalid_signed_amount" },
      ]),
    );
  });

  it("refuses a negative amount where the contract allows none, and duplicate rule codes", () => {
    const model = modelFromContent(content("350.00", "600.00"));
    const result = contentFromModel({ ...model, rules: [{ ...model.rules[0], amount: "-1.00" }, { ...model.rules[1], code: "visit" }, model.rules[2]] });
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.errors).toEqual(
      expect.arrayContaining([
        { pointer: "/rules/0/amount", code: "invalid_amount" },
        { pointer: "/rules/1/code", code: "duplicate" },
      ]),
    );
  });

  it("requires an English label", () => {
    const model = modelFromContent(content("350.00", "600.00"));
    const result = contentFromModel({ ...model, rules: [{ ...model.rules[0], labels: [{ language: "am", text: "ጉብኝት" }] }, ...model.rules.slice(1)] });
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.errors).toEqual(expect.arrayContaining([expect.objectContaining({ code: "english_label_required" })]));
  });

  it("never presets whether a tax is included in the price: the maker must choose", () => {
    expect(emptyRule("TAX").inclusive).toBe("");
    const model = modelFromContent(everyRule);
    const tax = model.rules.findIndex((rule) => rule.type === "TAX");
    const unchosen = { ...model, rules: model.rules.map((rule, index) => (index === tax ? { ...rule, inclusive: "" as const } : rule)) };
    const result = contentFromModel(unchosen);
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.errors).toContainEqual({ pointer: `/rules/${tax}/inclusive`, code: "required" });
    const included = contentFromModel({ ...model, rules: model.rules.map((rule, index) => (index === tax ? { ...rule, inclusive: "true" as const } : rule)) });
    expect(included.ok && included.content.rules[tax]).toMatchObject({ type: "TAX", inclusive: true });
  });

  it("keeps empty optional parts as saved, so an unchanged book keeps its content", () => {
    const saved: PriceBookContent = {
      ...content("350.00", "600.00"),
      rules: [
        { type: "BASE", code: "visit", labels: { en: "Visit (illustrative)" }, amount: "350.00", when: {} },
        { type: "MINIMUM", code: "minimum", labels: { en: "Minimum (illustrative)" }, amount: "400.00", when: { conditions: [] } },
        { type: "ROUNDING", code: "rounding", labels: { en: "Rounding (illustrative)" }, increment: "1", mode: "HALF_UP", lineMode: "HALF_UP" },
      ],
      testCases: [{ name: "two-bedrooms", input: { variant: "regular", dimensions: { bedrooms: 2 }, conditions: [] }, expected: { total: "600.00", lines: [] } }],
    };
    expect(build(modelFromContent(saved))).toEqual(saved);
    // A new rule without conditions still gets no `when`.
    const added = build({ ...modelFromContent(saved), rules: [...modelFromContent(saved).rules, { ...emptyRule("BASE"), code: "extra", labels: [{ language: "en", text: "Extra" }], amount: "1.00" }] });
    expect(added.rules[3]).not.toHaveProperty("when");
  });

  it("treats keys such as constructor and __proto__ as plain keys", () => {
    const model = modelFromContent(content("350.00", "600.00"));
    const withKeys: PriceBookDraft = {
      ...model,
      dimensions: [...model.dimensions, { key: "constructor", kind: "CODES" }],
      testCases: [{ ...model.testCases[0], dimensions: [...model.testCases[0].dimensions, { key: "constructor", value: "oven, fridge" }] }],
    };
    const built = build(withKeys);
    expect(Object.hasOwn(built.dimensions, "constructor")).toBe(true);
    expect(built.dimensions.constructor).toBe("CODES");
    expect(built.testCases[0].input.dimensions.constructor).toEqual(["oven", "fridge"]);
    const proto = contentFromModel({ ...model, dimensions: [{ key: "__proto__", kind: "COUNT" }] });
    expect(proto.ok).toBe(false);
  });
});
