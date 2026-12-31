import { createTranslator, type Locale } from "@home-service/i18n/admin";

import type { PriceBookContent } from "./api";
import styles from "./catalogue.module.css";
import { diffContent } from "./diff";
import { formatMoney } from "./money";
import { describeRule } from "./rules-text";
import { pickLabel, StatusChip } from "./ui";

/** A version's rules, in evaluation order, as a read-only table. */
export function RulesTable({ locale, content }: { locale: Locale; content: PriceBookContent }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <div className={styles.tableFrame}>
      <table className={styles.table}>
        <caption className="visually-hidden">{t("rules.caption")}</caption>
        <thead>
          <tr className={`text-label-m ${styles.head}`}>
            <th scope="col">{t("rules.column.rule")}</th>
            <th scope="col">{t("rules.column.type")}</th>
            <th scope="col">{t("rules.column.value")}</th>
          </tr>
        </thead>
        <tbody>
          {content.rules.map((rule) => (
            <tr key={rule.code} className={styles.row}>
              <th scope="row">
                <div className={styles.cellStack}>
                  <span className="text-label-l">{pickLabel(locale, rule.labels)}</span>
                  <span className={`text-body-s ${styles.code}`}>{rule.code}</span>
                </div>
              </th>
              <td className="text-body-m">{t("ruleType.label", { type: rule.type })}</td>
              <td className="text-body-m">{describeRule(locale, rule, content.currency)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** A version's price test cases (their inputs and expected prices), read-only. */
export function TestCasesTable({ locale, content }: { locale: Locale; content: PriceBookContent }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <div className={styles.tableFrame}>
      <table className={styles.table}>
        <caption className="visually-hidden">{t("testCases.caption")}</caption>
        <thead>
          <tr className={`text-label-m ${styles.head}`}>
            <th scope="col">{t("testRun.column.case")}</th>
            <th scope="col">{t("testCases.column.input")}</th>
            <th scope="col">{t("testRun.column.expected")}</th>
          </tr>
        </thead>
        <tbody>
          {content.testCases.map((testCase) => (
            <tr key={testCase.name} className={styles.row}>
              <th scope="row" className="text-label-l">
                {testCase.name}
              </th>
              <td className="text-body-s">
                {[
                  t("testCases.variant", { variant: testCase.input.variant }),
                  ...Object.entries(testCase.input.dimensions).map(([key, value]) =>
                    t("testCases.dimension", { key, value: Array.isArray(value) ? value.join(", ") : String(value) }),
                  ),
                  ...(testCase.input.conditions ?? []).map((condition) => t("condition.label", { condition })),
                ].join(" · ")}
              </td>
              <td className="text-body-m">
                <div className={styles.cellStack}>
                  <span className={styles.numeric}>{formatMoney(locale, { amount: testCase.expected.total, currency: content.currency })}</span>
                  {(testCase.expected.lines ?? []).map((line) => (
                    <span key={line.rule} className={`text-body-s ${styles.secondary}`}>
                      {t("testCases.line", { rule: line.rule, amount: formatMoney(locale, { amount: line.amount, currency: content.currency }) })}
                    </span>
                  ))}
                </div>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/**
 * The frame's "Compare v14 → v15" table: every rule of both versions with its value in each, the
 * changed rows highlighted, then the variants and dimensions that changed.
 */
export function ComparisonTable({
  locale,
  before,
  after,
  beforeVersion,
  afterVersion,
}: {
  locale: Locale;
  before: PriceBookContent;
  after: PriceBookContent;
  beforeVersion: number;
  afterVersion: number;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const diff = diffContent(before, after);
  const changed = diff.rules.some((row) => row.change !== "unchanged") || diff.variantsAdded.length + diff.variantsRemoved.length + diff.dimensionsChanged.length > 0;
  return (
    <>
      <div className={styles.tableFrame}>
        <table className={styles.table}>
          <caption className="visually-hidden">{t("compare.title", { before: beforeVersion, after: afterVersion })}</caption>
          <thead>
            <tr className={`text-label-m ${styles.head}`}>
              <th scope="col">{t("rules.column.rule")}</th>
              <th scope="col">{t("compare.version", { version: beforeVersion })}</th>
              <th scope="col">{t("compare.version", { version: afterVersion })}</th>
              <th scope="col">
                <span className="visually-hidden">{t("compare.change")}</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {diff.rules.map((row) => {
              const rule = row.after ?? row.before;
              return (
                <tr key={row.code} className={`${styles.row} ${row.change === "unchanged" ? "" : styles.rowWarning}`} data-change={row.change}>
                  <th scope="row">
                    <div className={styles.cellStack}>
                      <span className="text-label-l">{rule === null ? row.code : pickLabel(locale, rule.labels)}</span>
                      <span className={`text-body-s ${styles.code}`}>{row.code}</span>
                    </div>
                  </th>
                  <td className="text-body-m">{row.before === null ? t("compare.none") : describeRule(locale, row.before, before.currency)}</td>
                  <td className="text-body-m">{row.after === null ? t("compare.none") : describeRule(locale, row.after, after.currency)}</td>
                  <td>{row.change === "unchanged" ? null : <StatusChip tone="warning" label={t("compare.changeLabel", { change: row.change })} />}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      {diff.variantsAdded.length + diff.variantsRemoved.length > 0 ? (
        <p className="text-body-m">
          {t("compare.variants", { added: diff.variantsAdded.join(", ") || "–", removed: diff.variantsRemoved.join(", ") || "–" })}
        </p>
      ) : null}
      {diff.dimensionsChanged.map((entry) => (
        <p key={entry.key} className="text-body-m">
          {t("compare.dimension", { key: entry.key, before: entry.before ?? "–", after: entry.after ?? "–" })}
        </p>
      ))}
      {changed ? null : <p className={`text-body-m ${styles.secondary}`}>{t("compare.noChanges")}</p>}
    </>
  );
}
