import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Chip, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import type { CustomerRequestSummary } from "@/lib/api/booking";
import type { CatalogueNames } from "@/lib/catalogue/server";
import { instantDateText, type DisplayPreferences } from "@/lib/format/when";

import { REQUEST_STATUS_CHIP } from "./model";
import requestStyles from "./Requests.module.css";
import { serviceText } from "./text";

/**
 * "Requests and offers" in the account (Figma "Customer web / Account" navigation, 40:1034): the
 * customer's requests, newest first as the API lists them, each with its status and a link to
 * its page or its offer. Making a new request is the service pages' (P1.A3).
 */
export function RequestListView({
  locale,
  requests,
  nextCursor,
  names,
  timeZone,
  display,
}: {
  locale: Locale;
  requests: readonly CustomerRequestSummary[];
  nextCursor: string | null;
  names: CatalogueNames;
  timeZone: string;
  display: DisplayPreferences;
}) {
  const t = createTranslator(locale, "websiteRequests");
  return (
    <>
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{t("list.title")}</h1>
      </div>
      {requests.length === 0 ? (
        <section className={ui.card} aria-labelledby="requests-empty">
          <h2 id="requests-empty" className="text-title-s">
            {t("list.emptyTitle")}
          </h2>
          <p className={`text-body-m ${styles.secondary}`}>{t("list.emptyBody")}</p>
        </section>
      ) : (
        <ul className={styles.list} aria-label={t("list.title")}>
          {requests.map((request) => {
            const chip = REQUEST_STATUS_CHIP[request.status];
            const service = serviceText(names, request.serviceCode);
            const offerReady = request.status === "OFFERED" && request.currentOfferId !== undefined;
            return (
              <li key={request.id} className={`${ui.card} ${requestStyles.row}`}>
                <div className={styles.cardBody}>
                  <div className={styles.cardHead}>
                    <h2 className="text-title-s">{service}</h2>
                    <Chip tone={chip.tone} icon={chip.icon}>
                      {t(`status.${request.status}`)}
                    </Chip>
                  </div>
                  <p className={`text-body-s ${styles.secondary}`}>
                    {request.submittedAt === undefined
                      ? t("list.started", { reference: request.reference, date: instantDateText(locale, request.createdAt, timeZone, display) })
                      : t("list.submitted", { reference: request.reference, date: instantDateText(locale, request.submittedAt, timeZone, display) })}
                  </p>
                </div>
                <div className={styles.actions}>
                  {offerReady && (
                    <Link href={`/${locale}/account/offers/${request.currentOfferId}`} className={buttonClass("primary")} aria-label={t("list.viewOfferNamed", { reference: request.reference })}>
                      {t("list.viewOffer")}
                    </Link>
                  )}
                  <Link href={`/${locale}/account/requests/${request.id}`} className={buttonClass("secondary")} aria-label={t("list.viewNamed", { reference: request.reference })}>
                    {t("list.view")}
                  </Link>
                </div>
              </li>
            );
          })}
        </ul>
      )}
      {nextCursor !== null && (
        <Link href={`/${locale}/account/requests?cursor=${encodeURIComponent(nextCursor)}`} className={buttonClass("secondary")}>
          {t("list.more")}
        </Link>
      )}
    </>
  );
}
