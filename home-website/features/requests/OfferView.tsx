import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Breadcrumbs, DetailRows } from "@/components/ui/details";
import { FocusTarget } from "@/components/ui/FocusTarget";
import { Icon } from "@/components/ui/Icon";
import { Chip, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import type { CustomerOffer, CustomerOfferVersion, CustomerRequest } from "@/lib/api/booking";
import { catalogueName, type CatalogueNames } from "@/lib/catalogue/server";
import { formatDecimal, formatMoney } from "@/lib/format/money";
import { instantDateText, instantTimeText, remaining, type DisplayPreferences } from "@/lib/format/when";

import { acceptableVersionOf, OFFER_STATUS_CHIP, shownVersionOf } from "./model";
import type { RequestPageStatus } from "./outcome";
import { OfferDecision } from "./RequestForms";
import requestStyles from "./Requests.module.css";
import { scheduleText, serviceText } from "./text";

/** Within this many hours the expiry shows as a countdown ("Expires in 23 h"), else as a date. */
const COUNTDOWN_HOURS = 48;

function PriceBreakdown({ locale, version, illustrative }: { locale: Locale; version: CustomerOfferVersion; illustrative: boolean }) {
  const t = createTranslator(locale, "websiteRequests");
  const { price } = version;
  return (
    <section className={`${ui.card} ${styles.section}`} aria-labelledby="price-title">
      <div className={styles.cardHead}>
        <h2 id="price-title" className="text-title-s">
          {t("price.title")}
        </h2>
        {illustrative && (
          <Chip tone="danger" icon="info">
            {t("price.illustrative")}
          </Chip>
        )}
      </div>
      <dl className={requestStyles.priceLines}>
        {price.lines.map((line) => {
          const label = catalogueName(line.labels, locale) ?? line.rule;
          const detail =
            line.quantity !== undefined && line.unitAmount !== undefined
              ? t("price.perUnit", { quantity: line.quantity, unit: formatMoney(locale, line.unitAmount) })
              : line.percent !== undefined
                ? t("price.percent", { percent: formatDecimal(locale, line.percent) })
                : null;
          return (
            <div key={line.rule} className={requestStyles.priceLine}>
              <dt className="text-body-m">
                {label}
                {detail !== null && <span className={`text-caption ${styles.secondary}`}> {detail}</span>}
                {line.informational && <span className={`text-caption ${styles.secondary}`}> {t("price.informational")}</span>}
              </dt>
              <dd className={`text-label-l ${line.informational ? styles.secondary : ""}`}>{formatMoney(locale, line.amount)}</dd>
            </div>
          );
        })}
        <div className={`${requestStyles.priceLine} ${requestStyles.priceTotal}`}>
          <dt className="text-title-s">
            {/* OPEN-QUESTION (P1.A0-C, Q9, booking.yaml OfferPrice): whether a recurring plan's price is per
                visit, per cycle or for the whole plan is not settled. Placeholder, as the contract's: the
                snapshot prices one occurrence, so a recurring offer's total is labelled per visit. */}
            {version.agreementKind === "ONE_TIME_ORDER" ? t("price.total") : t("price.totalPerVisit")}
          </dt>
          <dd className="text-title-s">{formatMoney(locale, price.total)}</dd>
        </div>
      </dl>
      <p className={`text-caption ${styles.secondary}`}>{t("price.final")}</p>
    </section>
  );
}

function ScopeCard({ locale, title, items, included }: { locale: Locale; title: string; items: CustomerOfferVersion["inclusions"]; included: boolean }) {
  if (items.length === 0) return null;
  const id = included ? "included-title" : "excluded-title";
  return (
    <section className={`${ui.card} ${styles.section}`} aria-labelledby={id}>
      <h2 id={id} className="text-title-s">
        {title}
      </h2>
      <ul className={requestStyles.scope}>
        {items.map((item) => (
          <li key={item.code} className={`text-body-m ${included ? requestStyles.included : requestStyles.excluded}`}>
            <Icon name={included ? "check" : "close-small"} size={20} />
            <span>{catalogueName(item.names, locale) ?? item.code}</span>
          </li>
        ))}
      </ul>
    </section>
  );
}

/** What happened to a version that can no longer be accepted. */
function DecidedNotice({ locale, version, requestHref }: { locale: Locale; version: CustomerOfferVersion; requestHref: string }) {
  const t = createTranslator(locale, "websiteRequests");
  switch (version.status) {
    case "ACCEPTED":
      return (
        <Notice tone="success" title={t("decided.ACCEPTED")}>
          <Link href={`/${locale}/account/orders`} className={buttonClass("secondary")}>
            {t("decided.viewOrders")}
          </Link>
        </Notice>
      );
    case "REJECTED":
      return (
        <Notice tone="info" title={t("decided.REJECTED")}>
          {version.rejectionReason !== undefined && <p>{t("decided.yourReason", { reason: version.rejectionReason })}</p>}
        </Notice>
      );
    case "WITHDRAWN":
      return <Notice tone="warning" title={t("decided.WITHDRAWN")}>{version.withdrawalMessage !== undefined && <p>{version.withdrawalMessage}</p>}</Notice>;
    case "EXPIRED":
    case "SUPERSEDED":
    case "SENT":
    case "DRAFT":
      return (
        <Notice tone="warning" title={t(version.status === "SUPERSEDED" ? "decided.SUPERSEDED" : "decided.EXPIRED")}>
          <Link href={requestHref} className={buttonClass("secondary")}>
            {t("decided.viewRequest")}
          </Link>
        </Notice>
      );
  }
}

/**
 * Figma "Customer web / Offer / Ready" (38:869), "Offer revised" (26:2035) and "Offer expired"
 * (26:2115): the version the customer can accept, or the latest one with what happened to it.
 * Every amount is the API's (the version's stored price snapshot), formatted only.
 */
export function OfferView({
  locale,
  offer,
  request,
  names,
  location,
  display,
  now,
  status,
}: {
  locale: Locale;
  offer: CustomerOffer;
  request: CustomerRequest | null;
  names: CatalogueNames;
  location: string | null;
  display: DisplayPreferences;
  now: number;
  status: RequestPageStatus | null;
}) {
  const t = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const acceptable = acceptableVersionOf(offer, now);
  const version = shownVersionOf(offer, now);
  const chip = OFFER_STATUS_CHIP[version.status];
  const schedule = scheduleText(locale, version.schedule, display);
  const expiresIn = acceptable === null ? null : remaining(acceptable.expiresAt, now);
  const expiry = (instant: string) => t("when.at", { date: instantDateText(locale, instant, version.timeZone, display), time: instantTimeText(locale, instant, version.timeZone, display) });
  const requestHref = `/${locale}/account/requests/${offer.requestId}`;
  const requestReference = request?.reference ?? t("offer.request");
  const service = serviceText(names, version.serviceCode, version.variantCode);

  return (
    <>
      <Breadcrumbs
        label={t("breadcrumbs")}
        crumbs={[
          { label: account("overview.title"), href: `/${locale}/account` },
          { label: t("list.title"), href: `/${locale}/account/requests` },
          { label: requestReference, href: requestHref },
          { label: t("offer.crumb") },
        ]}
      />
      <div className={styles.pageHeader}>
        <div className={requestStyles.heading}>
          <h1 className="text-title-l">{acceptable !== null ? t("offer.readyTitle") : t("offer.title")}</h1>
          <p className={`text-body-s ${styles.secondary}`}>{t("offer.reference", { reference: offer.reference, service })}</p>
        </div>
        {acceptable !== null ? (
          <Chip tone="warning" icon="clock">
            {expiresIn !== null && expiresIn.hours < COUNTDOWN_HOURS ? t("offer.expiresIn", { hours: expiresIn.hours, minutes: expiresIn.minutes }) : t("offer.expiresAt", { when: expiry(acceptable.expiresAt) })}
          </Chip>
        ) : (
          <Chip tone={chip.tone} icon={chip.icon}>
            {t(`offerStatus.${version.status}`)}
          </Chip>
        )}
      </div>

      {status === "rejected" && (
        <FocusTarget focusKey={status}>
          <Notice tone="success" role="status">
            {t("pageStatus.rejected")}
          </Notice>
        </FocusTarget>
      )}
      {acceptable !== null && acceptable.version > 1 && (
        <Notice tone="info" title={t("offer.revisedTitle", { version: acceptable.version })}>
          {t("offer.revisedBody")}
        </Notice>
      )}
      {acceptable === null && <DecidedNotice locale={locale} version={version} requestHref={requestHref} />}
      {version.messageToCustomer !== undefined && (
        <Notice tone="info" title={t("offer.message")}>
          <p>{version.messageToCustomer}</p>
        </Notice>
      )}

      <div className={requestStyles.columns}>
        <div className={`${requestStyles.main} ${requestStyles.cardGrid}`}>
          <section className={`${ui.card} ${styles.section}`} aria-labelledby="schedule-title">
            <h2 id="schedule-title" className="text-title-s">
              {t("offer.schedule")}
            </h2>
            <DetailRows
              rows={[
                { label: t("details.when"), value: schedule.when },
                { label: t("details.time"), value: schedule.time },
                ...(location !== null ? [{ label: t("details.where"), value: location }] : []),
              ]}
            />
          </section>
          <section className={`${ui.card} ${styles.section}`} aria-labelledby="provider-title">
            <h2 id="provider-title" className="text-title-s">
              {t("offer.provider")}
            </h2>
            <p className={`text-body-m ${styles.secondary}`}>{t(`arrangement.${version.providerArrangement.kind}`)}</p>
          </section>
          <ScopeCard locale={locale} title={t("offer.included")} items={version.inclusions} included />
          <ScopeCard locale={locale} title={t("offer.excluded")} items={version.exclusions} included={false} />
          {version.policies.length > 0 && (
            <section className={`${ui.card} ${requestStyles.terms}`} aria-labelledby="terms-title">
              <Icon name="file-text" size={20} />
              <div>
                <h2 id="terms-title" className="text-label-l">
                  {t("terms.title")}
                </h2>
                {/* OPEN-QUESTION (booking.yaml PolicyVersionRef, P1.A0-C Q13): the policies' terms come from a
                    policy read operation that does not exist yet, and clients show nothing they cannot
                    resolve as accepted terms; whether acceptance records the terms version is Q13.
                    Placeholder: only which policies apply is named here, never their terms. */}
                <p className={`text-body-s ${styles.secondary}`}>
                  {t("terms.applies", { policies: new Intl.ListFormat(locale, { type: "conjunction" }).format(version.policies.map((policy) => t(`policy.${policy.kind}`))) })}
                </p>
              </div>
            </section>
          )}
        </div>

        <div className={requestStyles.side}>
          <PriceBreakdown locale={locale} version={version} illustrative={names.illustrative(version.serviceCode)} />
          {acceptable !== null && <OfferDecision locale={locale} offerId={offer.id} offerVersion={acceptable.version} timeZone={acceptable.timeZone} display={display} />}
        </div>
      </div>
    </>
  );
}
