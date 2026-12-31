import { createTranslator, type Locale } from "@home-service/i18n/admin";

import { PageHeader } from "@/components/states/States";

import type { TranslationsState } from "./load";
import styles from "./market-setup.module.css";
import { formatInstant } from "./time";
import { LoadFailureView, MarketHeader, marketHref, StatusChip } from "./ui";

/**
 * Translation status per language (getAdminMarketTranslationStatus): for each of the market's
 * languages and each area (market settings, legal documents, catalogue, notification templates,
 * training, client messages), how many texts there are, how many are missing and how many still
 * need a native speaker's review. An area whose source could not answer shows as unavailable.
 */
export function TranslationsView({ locale, state, code }: { locale: Locale; state: TranslationsState; code: string }) {
  const t = createTranslator(locale, "adminMarketSetup");
  if (state.kind === "failed") {
    return <LoadFailureView locale={locale} failure={state} retryHref={marketHref(code, "translations")} header={<PageHeader title={t("translations.title")} />} />;
  }
  const { market, status } = state;
  const number = new Intl.NumberFormat(locale);
  return (
    <>
      <MarketHeader
        locale={locale}
        market={market}
        tab="translations"
        title={t("translations.title")}
        subtitle={t("translations.subtitle", { when: formatInstant(locale, status.evaluatedAt, market.timeZone) })}
      />
      {status.languages.map((language) => (
        <section key={language.language} className={styles.card} aria-labelledby={`translations-${language.language}`}>
          <div className={styles.sectionHead}>
            <h2 id={`translations-${language.language}`} className="text-title-s">
              {t("translations.language", { language: language.language })}
            </h2>
            {language.complete ? (
              <StatusChip tone="success" icon="check-small" label={t("translations.complete")} />
            ) : (
              <StatusChip tone="danger" icon="alert-circle" label={t("translations.incomplete")} />
            )}
          </div>
          <div className={styles.tableFrame}>
            <table className={styles.table}>
              <caption className="visually-hidden">{t("translations.language", { language: language.language })}</caption>
              <thead>
                <tr className={`text-label-s ${styles.head}`}>
                  <th scope="col">{t("translations.column", { column: "area" })}</th>
                  <th scope="col" className={styles.numeric}>
                    {t("translations.column", { column: "total" })}
                  </th>
                  <th scope="col" className={styles.numeric}>
                    {t("translations.column", { column: "missing" })}
                  </th>
                  <th scope="col" className={styles.numeric}>
                    {t("translations.column", { column: "needsReview" })}
                  </th>
                </tr>
              </thead>
              <tbody>
                {language.areas.map((area) => (
                  <tr key={area.area} className={styles.row}>
                    <th scope="row" className="text-label-m">
                      {t("translations.area", { area: area.area })}
                    </th>
                    {area.available ? (
                      <>
                        <td className={`text-body-s ${styles.numeric}`}>{number.format(area.total)}</td>
                        <td className={`text-body-s ${styles.numeric} ${area.missing > 0 ? styles.fieldError : ""}`}>{number.format(area.missing)}</td>
                        <td className={`text-body-s ${styles.numeric}`}>{number.format(area.needsReview)}</td>
                      </>
                    ) : (
                      <td colSpan={3}>
                        <StatusChip tone="warning" label={t("translations.unavailable")} />
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      ))}
    </>
  );
}
