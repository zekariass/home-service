import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Breadcrumbs, DetailRows } from "@/components/ui/details";
import { Chip, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { scheduleText, serviceText } from "@/features/requests/text";
import requestStyles from "@/features/requests/Requests.module.css";
import type { CustomerVisitSummary } from "@/lib/api/fulfilment";
import type { CustomerAgreement } from "@/lib/api/scheduling";
import type { CatalogueNames } from "@/lib/catalogue/server";
import { formatMoney } from "@/lib/format/money";
import { type DisplayPreferences } from "@/lib/format/when";

import { AGREEMENT_STATUS_CHIP } from "./model";
import { VisitTable } from "./OrdersView";

/**
 * Figma "Customer web / Order details / Recurring plan" (28:2151): one order or plan, its schedule
 * in effect, where, the agreed price as the API sent it, and its upcoming visits. What is owed is
 * billing's invoices (P1.W1c); changes to a plan (skip, pause, reschedule) are later tasks.
 */
export function AgreementView({
  locale,
  agreement,
  visits,
  names,
  location,
  display,
}: {
  locale: Locale;
  agreement: CustomerAgreement;
  visits: readonly CustomerVisitSummary[] | null;
  names: CatalogueNames;
  location: string | null;
  display: DisplayPreferences;
}) {
  const t = createTranslator(locale, "websiteOrders");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const shell = createTranslator(locale, "websiteShell");
  const chip = AGREEMENT_STATUS_CHIP[agreement.status];
  const service = serviceText(names, agreement.serviceCode, agreement.variantCode);
  const schedule = scheduleText(locale, agreement.schedule, display);
  const priceWithheld = agreement.withheld?.includes("PRICE") === true;
  const rows = [
    { label: t("agreementPage.kind"), value: t(`kind.${agreement.kind}`) },
    { label: requests("details.when"), value: schedule.when },
    { label: requests("details.time"), value: schedule.time },
    ...(location !== null ? [{ label: requests("details.where"), value: location }] : []),
    ...(agreement.agreedPrice !== undefined && !priceWithheld
      ? [{ label: agreement.kind === "PLACEMENT" ? t("agreementPage.pricePerMonth") : t("agreementPage.pricePerVisit"), value: formatMoney(locale, agreement.agreedPrice) }]
      : []),
    { label: t("agreementPage.role"), value: t(`role.${agreement.role}`) },
  ];
  return (
    <>
      <Breadcrumbs
        label={requests("breadcrumbs")}
        crumbs={[{ label: account("overview.title"), href: `/${locale}/account` }, { label: t("orders.title"), href: `/${locale}/account/orders` }, { label: agreement.reference }]}
      />
      <div className={styles.pageHeader}>
        <div className={requestStyles.heading}>
          <h1 className="text-title-l">{service}</h1>
          <p className={`text-body-s ${styles.secondary}`}>{t("agreementPage.reference", { reference: agreement.reference })}</p>
        </div>
        <Chip tone={chip.tone} icon={chip.icon}>
          {t(`agreement.${agreement.status}`)}
        </Chip>
      </div>

      {agreement.status === "AWAITING_PAYMENT" && <Notice tone="warning">{t("agreementPage.awaitingPayment")}</Notice>}
      {priceWithheld && <Notice tone="info">{t("agreementPage.priceWithheld")}</Notice>}

      <section className={`${ui.card} ${styles.section}`} aria-labelledby="agreement-details-title">
        <h2 id="agreement-details-title" className="text-title-s">
          {t("agreementPage.details")}
        </h2>
        <DetailRows rows={rows} />
        {agreement.offerId !== undefined && (
          <div>
            <Link href={`/${locale}/account/offers/${agreement.offerId}`} className={buttonClass("secondary")}>
              {t("agreementPage.viewOffer")}
            </Link>
          </div>
        )}
      </section>

      <section className={styles.section} aria-labelledby="agreement-visits-title">
        <h2 id="agreement-visits-title" className="text-title-s">
          {t("agreementPage.upcoming")}
        </h2>
        {visits === null ? (
          <p className="text-body-m">{shell("states.errorBody")}</p>
        ) : visits.length === 0 ? (
          <div className={ui.card}>
            <p className="text-body-m">{t("visits.empty.UPCOMING")}</p>
          </div>
        ) : (
          <VisitTable locale={locale} visits={visits} names={names} display={display} caption={t("agreementPage.upcoming")} />
        )}
      </section>
    </>
  );
}
