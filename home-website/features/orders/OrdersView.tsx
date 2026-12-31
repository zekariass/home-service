import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Chip, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { serviceText } from "@/features/requests/text";
import type { CustomerVisitSummary, VisitPeriod } from "@/lib/api/fulfilment";
import type { CustomerAgreementSummary } from "@/lib/api/scheduling";
import type { CatalogueNames } from "@/lib/catalogue/server";
import { instantDateText, instantTimeText, type DisplayPreferences } from "@/lib/format/when";

import { AGREEMENT_STATUS_CHIP, OCCURRENCE_STATUS_CHIP } from "./model";
import orderStyles from "./Orders.module.css";

/** A visit's date, and its start and end times, at the service location. */
export function visitWhen(locale: Locale, visit: { startsAt: string; endsAt: string; timeZone: string }, display: DisplayPreferences): { readonly date: string; readonly time: string } {
  const t = createTranslator(locale, "websiteRequests");
  return {
    date: instantDateText(locale, visit.startsAt, visit.timeZone, display),
    time: t("schedule.time", { start: instantTimeText(locale, visit.startsAt, visit.timeZone, display), end: instantTimeText(locale, visit.endsAt, visit.timeZone, display) }),
  };
}

/** The lead provider's first name, or that one is still being found. */
function providerText(locale: Locale, visit: CustomerVisitSummary): string {
  const t = createTranslator(locale, "websiteOrders");
  const lead = visit.providers.find((provider) => provider.role === "LEAD") ?? visit.providers[0];
  if (lead === undefined) return t("visits.assigning");
  return visit.providers.length > 1 ? t("visits.team", { name: lead.firstName, others: visit.providers.length - 1 }) : lead.firstName;
}

/** The visits of one period as a table (Figma 40:1034); each row links to the visit. */
export function VisitTable({ locale, visits, names, display, caption }: { locale: Locale; visits: readonly CustomerVisitSummary[]; names: CatalogueNames; display: DisplayPreferences; caption: string }) {
  const t = createTranslator(locale, "websiteOrders");
  return (
    <div className={`${ui.card} ${orderStyles.tableCard}`}>
      <table className={orderStyles.table}>
        <caption className="visually-hidden">{caption}</caption>
        <thead>
          <tr className="text-label-m">
            <th scope="col">{t("visits.reference")}</th>
            <th scope="col">{t("visits.service")}</th>
            <th scope="col">{t("visits.when")}</th>
            <th scope="col">{t("visits.provider")}</th>
            <th scope="col">{t("visits.status")}</th>
          </tr>
        </thead>
        <tbody>
          {visits.map((visit) => {
            const when = visitWhen(locale, visit, display);
            const chip = OCCURRENCE_STATUS_CHIP[visit.occurrenceStatus];
            return (
              <tr key={visit.occurrenceId}>
                <th scope="row" className="text-label-l">
                  <Link href={`/${locale}/account/visits/${visit.occurrenceId}`} className={orderStyles.rowLink}>
                    {visit.agreementReference}
                    <span className="visually-hidden">
                      {" "}
                      {t("visits.openVisit", { date: when.date })}
                    </span>
                  </Link>
                </th>
                <td className="text-body-m">{visit.serviceCode === undefined ? "" : serviceText(names, visit.serviceCode, visit.variantCode)}</td>
                <td>
                  <span className={`text-label-l ${orderStyles.block}`}>{when.date}</span>
                  <span className={`text-body-s ${styles.secondary}`}>{when.time}</span>
                </td>
                <td className="text-body-m">{providerText(locale, visit)}</td>
                <td>
                  <Chip tone={chip.tone} icon={chip.icon}>
                    {t(`occurrence.${visit.occurrenceStatus}`)}
                  </Chip>
                  {visit.canRate && (
                    <Link href={`/${locale}/account/visits/${visit.occurrenceId}/rate`} className={`text-label-m ${orderStyles.rateLink}`}>
                      {t("visits.rate")}
                    </Link>
                  )}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/**
 * Figma "Customer web / Account / Orders and visits" (40:1034): the next visit, the customer's
 * orders and plans, and their visits by period. "To pay" and "Pay now" are the payments pages
 * (P1.W1c), "Book a service" the service pages (P1.A3). The design's "Cancelled" tab has no
 * operation (fulfilment.yaml listMyVisits has UPCOMING and PAST): cancelled visits are in Past.
 */
export function OrdersView({
  locale,
  period,
  visits,
  nextCursor,
  nextVisit,
  agreements,
  agreementsCursor,
  names,
  display,
}: {
  locale: Locale;
  period: VisitPeriod;
  /** The visits of the period, or null when they could not be read. */
  visits: readonly CustomerVisitSummary[] | null;
  nextCursor: string | null;
  nextVisit: CustomerVisitSummary | null;
  /** The customer's orders and plans, or null when they could not be read. */
  agreements: readonly CustomerAgreementSummary[] | null;
  /** The cursor of the next page of orders and plans, or null on the last page. */
  agreementsCursor: string | null;
  names: CatalogueNames;
  display: DisplayPreferences;
}) {
  const t = createTranslator(locale, "websiteOrders");
  const shell = createTranslator(locale, "websiteShell");
  const base = `/${locale}/account/orders`;
  const next = nextVisit === null ? null : { visit: nextVisit, when: visitWhen(locale, nextVisit, display), chip: OCCURRENCE_STATUS_CHIP[nextVisit.occurrenceStatus] };
  return (
    <>
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{t("orders.title")}</h1>
      </div>

      <div className={orderStyles.summary}>
        <section className={`${ui.card} ${styles.cardBody}`} aria-labelledby="next-visit-title">
          <h2 id="next-visit-title" className={`text-label-m ${styles.secondary}`}>
            {t("orders.nextVisit")}
          </h2>
          {next === null ? (
            <p className="text-body-m">{t("orders.noNextVisit")}</p>
          ) : (
            <>
              <p className="text-title-s">
                <Link href={`/${locale}/account/visits/${next.visit.occurrenceId}`} className={orderStyles.titleLink}>
                  {t("orders.nextVisitWhen", { date: next.when.date, time: next.when.time })}
                </Link>
              </p>
              <p className={`text-body-m ${styles.secondary}`}>
                {next.visit.serviceCode === undefined ? next.visit.agreementReference : `${serviceText(names, next.visit.serviceCode, next.visit.variantCode)} · ${next.visit.agreementReference}`}
              </p>
              <div>
                <Chip tone={next.chip.tone} icon={next.chip.icon}>
                  {t(`occurrence.${next.visit.occurrenceStatus}`)}
                </Chip>
              </div>
            </>
          )}
        </section>

        <section className={`${ui.card} ${styles.cardBody} ${orderStyles.ordersCard}`} aria-labelledby="orders-list-title">
          <h2 id="orders-list-title" className={`text-label-m ${styles.secondary}`}>
            {t("orders.yourOrders")}
          </h2>
          {agreements === null ? (
            <p className="text-body-m">{shell("states.errorBody")}</p>
          ) : agreements.length === 0 ? (
            <p className="text-body-m">{t("orders.noOrders")}</p>
          ) : (
            <ul className={orderStyles.orderList}>
              {agreements.map((agreement) => {
                const chip = AGREEMENT_STATUS_CHIP[agreement.status];
                return (
                  <li key={agreement.id} className={orderStyles.orderItem}>
                    <div>
                      <Link href={`${base}/${agreement.id}`} className={`text-label-l ${orderStyles.titleLink}`}>
                        {serviceText(names, agreement.serviceCode, agreement.variantCode)}
                      </Link>
                      <p className={`text-body-s ${styles.secondary}`}>{t("orders.orderLine", { reference: agreement.reference, kind: t(`kind.${agreement.kind}`) })}</p>
                    </div>
                    <Chip tone={chip.tone} icon={chip.icon}>
                      {t(`agreement.${agreement.status}`)}
                    </Chip>
                  </li>
                );
              })}
            </ul>
          )}
          {agreementsCursor !== null && (
            <Link href={`${base}?${period === "PAST" ? "period=past&" : ""}orders=${encodeURIComponent(agreementsCursor)}`} className={`text-label-m ${orderStyles.titleLink}`}>
              {t("orders.more")}
            </Link>
          )}
        </section>
      </div>

      <section className={styles.section} aria-labelledby="visits-title">
        <h2 id="visits-title" className="visually-hidden">
          {t("visits.title")}
        </h2>
        <nav aria-label={t("visits.periods")}>
          <ul className={orderStyles.tabs}>
            {(["UPCOMING", "PAST"] as const).map((candidate) => (
              <li key={candidate}>
                <Link
                  href={candidate === "UPCOMING" ? base : `${base}?period=past`}
                  className={`text-label-l ${orderStyles.tab}`}
                  aria-current={candidate === period ? "page" : undefined}
                >
                  {t(`visits.period.${candidate}`)}
                </Link>
              </li>
            ))}
          </ul>
        </nav>
        {visits === null ? (
          <p className="text-body-m">{shell("states.errorBody")}</p>
        ) : visits.length === 0 ? (
          <div className={ui.card}>
            <p className="text-body-m">{t(`visits.empty.${period}`)}</p>
          </div>
        ) : (
          <VisitTable locale={locale} visits={visits} names={names} display={display} caption={t(`visits.period.${period}`)} />
        )}
        {nextCursor !== null && (
          <Link href={`${base}?${period === "PAST" ? "period=past&" : ""}cursor=${encodeURIComponent(nextCursor)}`} className={buttonClass("secondary")}>
            {t("visits.more")}
          </Link>
        )}
        <p className={`text-caption ${styles.secondary}`}>{t("visits.timesNote")}</p>
      </section>
    </>
  );
}
