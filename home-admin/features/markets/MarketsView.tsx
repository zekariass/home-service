import { createTranslator, type Locale } from "@home-service/i18n/admin";

import { EmptyState, ErrorState, PageHeader, SkeletonBar } from "@/components/states/States";

import type { MarketsState } from "./load";
import styles from "./MarketsView.module.css";

/**
 * The Markets page (reference module P0.05, contract markets.yaml listMarkets): the active
 * markets with their currency, languages and time zone. The layout follows the admin table of
 * "Admin / Market Pack / Uganda draft / 1440"; the states follow the States page.
 */
export function MarketsView({ locale, state }: { locale: Locale; state: MarketsState }) {
  const t = createTranslator(locale, "adminMarkets");
  const shell = createTranslator(locale, "adminShell");

  const header = <PageHeader title={t("page.title")} subtitle={t("page.subtitle")} />;

  if (state.kind === "unconfigured") {
    return (
      <>
        {header}
        <ErrorState title={shell("errors.configTitle")} body={shell("errors.configBody")} />
      </>
    );
  }
  if (state.kind === "failed") {
    return (
      <>
        {header}
        <ErrorState
          title={t("error.title")}
          body={t("error.body")}
          retry={{ label: shell("errors.retry"), href: "/markets" }}
          reference={state.correlationId === null ? undefined : shell("errors.reference", { reference: state.correlationId })}
        />
      </>
    );
  }
  if (state.markets.length === 0) {
    return (
      <>
        {header}
        <EmptyState icon="globe-active" title={t("empty.title")} body={t("empty.body")} action={{ label: t("empty.action"), href: "/markets" }} />
      </>
    );
  }

  const list = new Intl.ListFormat(locale, { style: "long", type: "conjunction" });
  return (
    <>
      {header}
      <div className={styles.tableFrame}>
        <table className={styles.table}>
          <caption className="visually-hidden">{t("table.caption")}</caption>
          <thead>
            <tr className={`text-label-m ${styles.head}`}>
              <th scope="col">{t("column.market")}</th>
              <th scope="col">{t("column.currency")}</th>
              <th scope="col">{t("column.languages")}</th>
              <th scope="col">{t("column.timeZone")}</th>
            </tr>
          </thead>
          <tbody>
            {state.markets.map((market) => (
              <tr key={market.code} className={styles.row}>
                <th scope="row" className="text-label-l">
                  {shell("market.name", { code: market.code, name: market.name })}
                  <span className={`text-body-s ${styles.code}`}>{market.code}</span>
                </th>
                <td className="text-body-m">
                  {t("currency.value", { code: market.defaultCurrency.code, exponent: market.defaultCurrency.exponent })}
                </td>
                <td className="text-body-m">
                  {list.format(market.languages.map((language) => t("language.name", { code: language.code, name: language.name })))}
                </td>
                <td className="text-body-m">{market.timeZone}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </>
  );
}

/** The Markets page while it loads: skeleton rows in the table's layout (States page). */
export function MarketsLoading({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminMarkets");
  return (
    <>
      <PageHeader title={t("page.title")} subtitle={t("page.subtitle")} />
      <div className={styles.tableFrame} role="status" aria-label={t("loading.label")}>
        <div className={styles.skeletonHead}>
          <SkeletonBar width="30%" />
        </div>
        {[0, 1, 2].map((row) => (
          <div key={row} className={styles.skeletonRow}>
            <SkeletonBar width="40%" height="md" />
            <SkeletonBar width="25%" />
            <SkeletonBar width="20%" />
          </div>
        ))}
      </div>
    </>
  );
}
