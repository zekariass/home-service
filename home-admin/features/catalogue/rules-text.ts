import { createTranslator, type Locale } from "@home-service/i18n/admin";
import type { Schema } from "@home-service/api-client";

import type { PriceRule } from "./api";
import { formatDecimal, formatMoney } from "./money";

/*
 * A price rule in words, for the read-only tables and the comparison with the superseded version.
 * Amounts are the book's decimal strings in its currency, shown as they are stored.
 */

function money(locale: Locale, amount: string, currency: string): string {
  return formatMoney(locale, { amount, currency });
}

function whenText(locale: Locale, when: Schema<"AdminPriceRuleWhen"> | undefined): string | null {
  if (when === undefined) return null;
  const t = createTranslator(locale, "adminCatalogue");
  const list = new Intl.ListFormat(locale, { style: "short", type: "conjunction" });
  const parts: string[] = [];
  if (when.variants !== undefined && when.variants.length > 0) parts.push(t("rule.whenVariants", { variants: when.variants.join(", ") }));
  for (const condition of when.conditions ?? []) parts.push(t("condition.label", { condition }));
  for (const test of when.dimensions ?? []) {
    if (test.equals !== undefined) parts.push(t("rule.whenTest", { test: "equals", dimension: test.dimension, value: String(test.equals), upper: "" }));
    else if (test.in !== undefined) parts.push(t("rule.whenTest", { test: "in", dimension: test.dimension, value: test.in.join(", "), upper: "" }));
    else if (test.includes !== undefined) parts.push(t("rule.whenTest", { test: "includes", dimension: test.dimension, value: test.includes, upper: "" }));
    else if (test.atLeast !== undefined && test.atMost !== undefined)
      parts.push(t("rule.whenTest", { test: "between", dimension: test.dimension, value: String(test.atLeast), upper: String(test.atMost) }));
    else if (test.atLeast !== undefined) parts.push(t("rule.whenTest", { test: "atLeast", dimension: test.dimension, value: String(test.atLeast), upper: "" }));
    else if (test.atMost !== undefined) parts.push(t("rule.whenTest", { test: "atMost", dimension: test.dimension, value: String(test.atMost), upper: "" }));
  }
  return parts.length === 0 ? null : t("rule.when", { conditions: list.format(parts) });
}

/** The rule's value in words: "ETB 150.00 per bedrooms", "10%", "To ETB 1.00, half up; lines half up". */
export function describeRule(locale: Locale, rule: PriceRule, currency: string): string {
  const t = createTranslator(locale, "adminCatalogue");
  let value: string;
  switch (rule.type) {
    case "BASE":
    case "MINIMUM":
      value = money(locale, rule.amount, currency);
      break;
    case "PER_UNIT":
      value = t("rule.perUnit", { amount: money(locale, rule.rate, currency), dimension: rule.dimension });
      break;
    case "TIERED":
      value = t("rule.tiered", {
        mode: t("tierMode.label", { mode: rule.mode }),
        dimension: rule.dimension,
        tiers: rule.tiers
          .map((tier) =>
            tier.upTo === undefined
              ? t("rule.tierRest", { amount: money(locale, tier.amount, currency) })
              : t("rule.tier", { upTo: tier.upTo, amount: money(locale, tier.amount, currency) }),
          )
          .join("; "),
      });
      break;
    case "SURCHARGE":
    case "DISCOUNT":
      value = rule.percent !== undefined ? t("rule.percent", { percent: formatDecimal(locale, rule.percent) }) : money(locale, rule.amount ?? "", currency);
      break;
    case "ROUNDING":
      value = t("rule.rounding", {
        increment: money(locale, rule.increment, currency),
        mode: t("roundingMode.label", { mode: rule.mode }),
        lineMode: t("roundingMode.label", { mode: rule.lineMode }),
      });
      break;
    case "TAX":
      value = t("rule.tax", { rate: formatDecimal(locale, rule.rate), inclusive: String(rule.inclusive), mode: t("roundingMode.label", { mode: rule.mode }) });
      break;
  }
  const when = whenText(locale, "when" in rule ? rule.when : undefined);
  return when === null ? value : `${value} · ${when}`;
}
