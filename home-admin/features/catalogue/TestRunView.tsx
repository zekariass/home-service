import { createTranslator, type Locale } from "@home-service/i18n/admin";

import type { PriceTestCaseResult, PriceTestRun } from "./api";
import styles from "./catalogue.module.css";
import { Money, pickLabel, StatusChip } from "./ui";

/** How many results of the tested version's own cases passed, and how many there are. */
export function ownResults(run: PriceTestRun): { passed: number; total: number } {
  const own = run.results.filter((result) => result.definedIn.version === run.tested.version && result.definedIn.key === run.tested.key);
  return { passed: own.filter((result) => result.outcome === "PASSED").length, total: own.length };
}

function OutcomeChip({ locale, outcome }: { locale: Locale; outcome: PriceTestCaseResult["outcome"] }) {
  const t = createTranslator(locale, "adminCatalogue");
  return outcome === "PASSED" ? (
    <StatusChip tone="success" icon="check-small" label={t("testRun.outcome", { outcome })} />
  ) : (
    <StatusChip tone="danger" icon="alert-circle" label={t("testRun.outcome", { outcome })} />
  );
}

/**
 * The price test run (pricing.yaml AdminPriceTestRun), as the frame's "Price test cases" table:
 * each case with its expected total, the total the backend computed and pass or fail. Results of
 * the superseded version's cases are the price changes the version makes (Design §5.6), so they are
 * marked as such. Each computed price's lines are shown on demand. Amounts are the API's strings.
 */
export function TestRunView({ locale, run, caption }: { locale: Locale; run: PriceTestRun; caption?: string }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <div className={styles.tableFrame}>
      <table className={styles.table}>
        <caption className="visually-hidden">{caption ?? t("testRun.caption")}</caption>
        <thead>
          <tr className={`text-label-m ${styles.head}`}>
            <th scope="col">{t("testRun.column.case")}</th>
            <th scope="col">{t("testRun.column.expected")}</th>
            <th scope="col">{t("testRun.column.result", { version: run.tested.version })}</th>
            <th scope="col">
              <span className="visually-hidden">{t("testRun.column.outcome")}</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {run.results.map((result) => {
            const own = result.definedIn.version === run.tested.version;
            return (
              <tr
                key={`${result.definedIn.version}-${result.name}`}
                className={`${styles.row} ${result.outcome === "PASSED" ? "" : styles.rowDanger}`}
                data-outcome={result.outcome}
              >
                <th scope="row">
                  <div className={styles.cellStack}>
                    <span className="text-label-l">{result.name}</span>
                    <span className={`text-body-s ${styles.secondary}`}>
                      {own ? t("testRun.definedIn.own", { version: result.definedIn.version }) : t("testRun.definedIn.superseded", { version: result.definedIn.version })}
                    </span>
                  </div>
                </th>
                <td className="text-body-m">
                  <Money locale={locale} value={result.expectedTotal} />
                </td>
                <td className="text-body-m">
                  {result.computed === undefined ? (
                    <span className={styles.secondary}>{t("testRun.notPriced")}</span>
                  ) : (
                    <details className={styles.details}>
                      <summary>
                        <Money locale={locale} value={result.computed.total} />
                      </summary>
                      <ul className={`text-body-s ${styles.lines}`} aria-label={t("testRun.linesLabel", { name: result.name })}>
                        {result.computed.lines.map((line, index) => (
                          <li key={`${line.rule}-${index}`} className={styles.line}>
                            <span>
                              {pickLabel(locale, line.labels)}
                              {line.quantity !== undefined && line.unitAmount !== undefined ? (
                                <span className={styles.secondary}>
                                  {" "}
                                  {t("testRun.quantity", { quantity: line.quantity })} <Money locale={locale} value={line.unitAmount} />
                                </span>
                              ) : null}
                              {line.informational ? <span className={styles.secondary}> {t("testRun.informational")}</span> : null}
                            </span>
                            <Money locale={locale} value={line.amount} />
                          </li>
                        ))}
                      </ul>
                    </details>
                  )}
                </td>
                <td>
                  <OutcomeChip locale={locale} outcome={result.outcome} />
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/** "11 of 12 pass", and whether the run as a whole passed. */
export function TestRunSummary({ locale, run }: { locale: Locale; run: PriceTestRun }) {
  const t = createTranslator(locale, "adminCatalogue");
  const passed = run.results.filter((result) => result.outcome === "PASSED").length;
  return <>{t("testRun.summary", { passed, total: run.results.length })}</>;
}
