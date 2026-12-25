// @vitest-environment jsdom
// "WCAG 2.2 AA checks pass on the main pages" (P1.W1): axe-core's WCAG 2.0, 2.1 and 2.2 A and AA
// rules on each main page, in English and Amharic, as rendered HTML (test/pages.tsx). Colour
// contrast needs a real layout engine, which jsdom does not have; the design tokens' contrast
// test (packages/design-tokens/test/tokens.test.ts) checks every text and background pair the
// components use instead.
import axe from "axe-core";
import { describe, expect, it } from "vitest";

import { mainPages } from "./pages";

// jsdom has no canvas; axe then skips its icon-font check (used by label-content-name-mismatch).
HTMLCanvasElement.prototype.getContext = (() => null) as typeof HTMLCanvasElement.prototype.getContext;

const TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22a", "wcag22aa"];

async function violationsOf(html: string) {
  document.open();
  document.write(html);
  document.close();
  const results = await axe.run(document, { runOnly: { type: "tag", values: TAGS }, rules: { "color-contrast": { enabled: false } } });
  return results.violations.map((violation) => `${violation.id}: ${violation.nodes.map((node) => node.target.join(" ")).join(", ")}`);
}

describe.each(["en", "am"] as const)("WCAG 2.2 AA (%s)", (locale) => {
  it.each(Object.keys(mainPages))("%s has no violations", async (name) => {
    expect(await violationsOf(mainPages[name]!(locale))).toEqual([]);
  });
});

describe("the checks can fail", () => {
  it("reports an input without a label and an image without text", async () => {
    const violations = await violationsOf('<!DOCTYPE html><html lang="en"><head><title>x</title></head><body><main><input type="text"><img src="x.png"></main></body></html>');
    expect(violations.map((violation) => violation.split(":")[0])).toEqual(expect.arrayContaining(["image-alt", "label"]));
  });
});
