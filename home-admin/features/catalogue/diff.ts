import type { PriceBookContent, PriceRule } from "./api";

/** JSON with every object's keys sorted, so two equal values always give the same text. */
export function canonicalJson(value: unknown): string {
  if (Array.isArray(value)) return `[${value.map(canonicalJson).join(",")}]`;
  if (typeof value === "object" && value !== null) {
    const entries = Object.entries(value as Record<string, unknown>)
      .filter(([, item]) => item !== undefined)
      .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0));
    return `{${entries.map(([key, item]) => `${JSON.stringify(key)}:${canonicalJson(item)}`).join(",")}}`;
  }
  return JSON.stringify(value);
}

export type Change = "added" | "removed" | "changed" | "unchanged";

export interface RuleDiff {
  readonly code: string;
  readonly change: Change;
  readonly before: PriceRule | null;
  readonly after: PriceRule | null;
}

/**
 * The rules of two price book versions side by side, by rule code (codes are unique in a book):
 * the tested version's rules in their order, then the superseded version's rules it no longer
 * has. A rule is changed when any of its properties differ (amounts compared as the strings the
 * book stores, never as numbers).
 */
export function diffRules(before: readonly PriceRule[], after: readonly PriceRule[]): RuleDiff[] {
  const old = new Map(before.map((rule) => [rule.code, rule]));
  const kept = new Set(after.map((rule) => rule.code));
  const rows: RuleDiff[] = after.map((rule) => {
    const previous = old.get(rule.code) ?? null;
    const change: Change = previous === null ? "added" : canonicalJson(previous) === canonicalJson(rule) ? "unchanged" : "changed";
    return { code: rule.code, change, before: previous, after: rule };
  });
  for (const rule of before) {
    if (!kept.has(rule.code)) rows.push({ code: rule.code, change: "removed", before: rule, after: null });
  }
  return rows;
}

export interface ContentDiff {
  readonly rules: readonly RuleDiff[];
  readonly variantsAdded: readonly string[];
  readonly variantsRemoved: readonly string[];
  readonly dimensionsChanged: readonly { readonly key: string; readonly before: string | null; readonly after: string | null }[];
  readonly currencyChanged: boolean;
}

/** What a version changes in the price book compared with the version it supersedes. */
export function diffContent(before: PriceBookContent, after: PriceBookContent): ContentDiff {
  const keys = [...new Set([...Object.keys(before.dimensions), ...Object.keys(after.dimensions)])];
  return {
    rules: diffRules(before.rules, after.rules),
    variantsAdded: after.variants.filter((code) => !before.variants.includes(code)),
    variantsRemoved: before.variants.filter((code) => !after.variants.includes(code)),
    dimensionsChanged: keys
      .map((key) => ({ key, before: before.dimensions[key] ?? null, after: after.dimensions[key] ?? null }))
      .filter((entry) => entry.before !== entry.after),
    currencyChanged: before.currency !== after.currency,
  };
}
