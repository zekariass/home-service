import { createTranslator, type Locale } from "@home-service/i18n";
import Link from "next/link";
import type { ReactNode } from "react";

import { Avatar, Breadcrumbs, Timeline } from "@/components/ui/details";
import { FocusTarget } from "@/components/ui/FocusTarget";
import { Chip, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { serviceText } from "@/features/requests/text";
import requestStyles from "@/features/requests/Requests.module.css";
import type { CustomerCheckInCode, CustomerVisit, CustomerVisitCompletion } from "@/lib/api/fulfilment";
import type { CatalogueNames } from "@/lib/catalogue/server";
import { instantDateText, instantTimeText, type DisplayPreferences } from "@/lib/format/when";

import { canConfirmCompletion, codeDigits, OCCURRENCE_STATUS_CHIP, visitSteps, type EndedStatus } from "./model";
import orderStyles from "./Orders.module.css";
import { visitWhen } from "./OrdersView";
import { qrDrawing } from "./qr";
import { ConfirmCompletionForm } from "./VisitForms";

/** The check-in code as the page shows it: the code, or why there is none. */
export type CheckInCodeState =
  | { readonly kind: "code"; readonly code: CustomerCheckInCode }
  /** 403: a payer who is not the recipient (a gift) never sees the recipient's code. */
  | { readonly kind: "recipient-only" }
  /** Could not be read (or no longer exists: 409 after the provider checked in). */
  | { readonly kind: "unavailable" }
  /** The visit's status has no code. */
  | { readonly kind: "none" };

export type VisitPageStatus = "confirmed" | "rated";

export function visitPageStatus(value: unknown): VisitPageStatus | null {
  return value === "confirmed" || value === "rated" ? value : null;
}

/**
 * Figma "Visit day / Arrived / Check-in code" (29:2614): the code the customer gives the provider
 * at the door, with its QR code. A secret of the signed-in customer only: rendered on the server
 * into this page, which is personal and never cached (Cache-Control no-store), never in a URL, a
 * log or a client script.
 */
function CheckInCodeCard({ locale, state, timeZone, display }: { locale: Locale; state: CheckInCodeState; timeZone: string; display: DisplayPreferences }) {
  const t = createTranslator(locale, "websiteOrders");
  if (state.kind === "none") return null;
  if (state.kind === "recipient-only") return <Notice tone="info" title={t("checkIn.title")}>{t("checkIn.recipientOnly")}</Notice>;
  if (state.kind === "unavailable") return <Notice tone="warning" title={t("checkIn.title")}>{t("checkIn.unavailable")}</Notice>;
  const { code } = state;
  const at = (instant: string) => instantTimeText(locale, instant, timeZone, display);
  if (code.disabled === true) return <Notice tone="warning" title={t("checkIn.title")}>{t("checkIn.disabled")}</Notice>;
  const qr = qrDrawing(code.qrValue);
  return (
    <section className={`${ui.card} ${orderStyles.checkIn}`} aria-labelledby="check-in-title">
      <h2 id="check-in-title" className="text-title-s">
        {t("checkIn.title")}
      </h2>
      <p className={`text-body-m ${styles.secondary}`}>{t("checkIn.explain")}</p>
      {code.lockedUntil !== undefined && (
        <Notice tone="warning" role="status">
          {t("checkIn.locked", { time: at(code.lockedUntil) })}
        </Notice>
      )}
      <p className={orderStyles.code}>
        <span className="visually-hidden">{t("checkIn.codeLabel", { code: code.code.split("").join(" ") })}</span>
        {codeDigits(code.code).map((digit, index) => (
          <span key={index} className={`text-display ${orderStyles.digit}`} aria-hidden="true">
            {digit}
          </span>
        ))}
      </p>
      {qr !== null && (
        <svg className={orderStyles.qr} viewBox={`0 0 ${qr.size} ${qr.size}`} width={192} height={192} role="img" aria-label={t("checkIn.qrLabel")} shapeRendering="crispEdges">
          <rect width={qr.size} height={qr.size} className={orderStyles.qrLight} />
          <path d={qr.path} className={orderStyles.qrDark} />
        </svg>
      )}
      <p className={`text-body-s ${styles.secondary}`}>{t("checkIn.valid", { from: at(code.validFrom), until: at(code.validUntil) })}</p>
      <p className={`text-body-s ${styles.secondary}`}>{t("checkIn.keepSecret")}</p>
    </section>
  );
}

/** Figma "Visit completed" (29:2863): the provider's note and photos, confirmation and rating. */
function CompletionCard({ locale, visit, completion }: { locale: Locale; visit: CustomerVisit; completion: CustomerVisitCompletion | null }) {
  const t = createTranslator(locale, "websiteOrders");
  return (
    <section className={`${ui.card} ${styles.section}`} aria-labelledby="completion-title">
      <h2 id="completion-title" className="text-title-s">
        {t("completion.title")}
      </h2>
      {completion?.noteForCustomer !== undefined && (
        <div className={styles.cardBody}>
          <h3 className="text-label-l">{t("completion.note")}</h3>
          <p className="text-body-m">{completion.noteForCustomer}</p>
        </div>
      )}
      {completion !== null && completion.photos.length > 0 && (
        <ul className={orderStyles.photos} aria-label={t("completion.photos")}>
          {completion.photos.map((photo, index) => (
            <li key={photo.id}>
              {/* A short-lived signed URL from the API: shown as it is, never fetched or cached by the website. */}
              {/* eslint-disable-next-line @next/next/no-img-element */}
              <img src={photo.url} alt={t("completion.photoAlt", { number: index + 1 })} className={orderStyles.photo} referrerPolicy="no-referrer" />
            </li>
          ))}
        </ul>
      )}
      {visit.completionConfirmedAt !== undefined ? (
        <p className="text-body-m">{t("completion.confirmed")}</p>
      ) : canConfirmCompletion(visit) ? (
        <>
          {/* OPEN-QUESTION (fulfilment.yaml confirmMyVisitCompletion, Q10): what confirming changes (and
              what happens when the customer does not) is not settled; the page only offers it. */}
          <p className="text-body-m">{t("completion.askConfirm")}</p>
          <ConfirmCompletionForm locale={locale} occurrenceId={visit.occurrenceId} />
        </>
      ) : null}
      {visit.rating.rated ? (
        <p className="text-body-m">{t("rating.thanks")}</p>
      ) : visit.rating.canRate ? (
        <div>
          <Link href={`/${locale}/account/visits/${visit.occurrenceId}/rate`} className={buttonClass("secondary")}>
            {t("visits.rate")}
          </Link>
        </div>
      ) : null}
    </section>
  );
}

export function VisitView({
  locale,
  visit,
  agreement,
  names,
  checkInCode,
  completion,
  display,
  status,
}: {
  locale: Locale;
  visit: CustomerVisit;
  /** The order's reference and service, when the agreement could be read. */
  agreement: { readonly reference: string; readonly serviceCode: string; readonly variantCode?: string } | null;
  names: CatalogueNames;
  checkInCode: CheckInCodeState;
  completion: CustomerVisitCompletion | null;
  display: DisplayPreferences;
  status: VisitPageStatus | null;
}) {
  const t = createTranslator(locale, "websiteOrders");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const when = visitWhen(locale, visit, display);
  const chip = OCCURRENCE_STATUS_CHIP[visit.occurrenceStatus];
  const at = (instant: string) => requests("when.at", { date: instantDateText(locale, instant, visit.timeZone, display), time: instantTimeText(locale, instant, visit.timeZone, display) });
  const meta: Record<string, string | undefined> = {
    arrived: visit.checkIn === undefined ? undefined : at(visit.checkIn.checkedInAt),
    started: visit.startedAt === undefined ? undefined : at(visit.startedAt),
    completed: visit.completedAt === undefined ? undefined : at(visit.completedAt),
  };
  const steps = visitSteps(visit.occurrenceStatus);
  const crumbs = [
    { label: account("overview.title"), href: `/${locale}/account` },
    { label: t("orders.title"), href: `/${locale}/account/orders` },
    ...(agreement !== null && visit.agreementId !== undefined ? [{ label: agreement.reference, href: `/${locale}/account/orders/${visit.agreementId}` }] : []),
    { label: t("visit.crumb") },
  ];
  return (
    <>
      <Breadcrumbs label={requests("breadcrumbs")} crumbs={crumbs} />
      <div className={styles.pageHeader}>
        <div className={requestStyles.heading}>
          <h1 className="text-title-l">{t("visit.title", { date: when.date })}</h1>
          <p className={`text-body-m ${styles.secondary}`}>
            {agreement === null ? when.time : `${when.time} · ${serviceText(names, agreement.serviceCode, agreement.variantCode)}`}
          </p>
        </div>
        <Chip tone={chip.tone} icon={chip.icon}>
          {t(`occurrence.${visit.occurrenceStatus}`)}
        </Chip>
      </div>

      {status !== null && (
        <FocusTarget focusKey={status}>
          <Notice tone="success" role="status">
            {t(`visit.status.${status}`)}
          </Notice>
        </FocusTarget>
      )}

      <div className={requestStyles.columns}>
        <div className={requestStyles.main}>
          <CheckInCodeCard locale={locale} state={checkInCode} timeZone={visit.timeZone} display={display} />
          {visit.occurrenceStatus === "COMPLETED" && <CompletionCard locale={locale} visit={visit} completion={completion} />}
          {steps === null ? (
            <Notice tone={visit.occurrenceStatus === "MISSED" || visit.occurrenceStatus === "NO_ACCESS" ? "danger" : "info"}>{t(`visit.ended.${visit.occurrenceStatus as EndedStatus}`)}</Notice>
          ) : (
            <section className={`${ui.card} ${styles.section}`} aria-labelledby="visit-progress-title">
              <h2 id="visit-progress-title" className="text-title-s">
                {t("visit.progress")}
              </h2>
              <Timeline
                label={t("visit.progress")}
                steps={steps.map((step) => ({ key: step.key, state: step.state, title: t(`visit.step.${step.key}`), ...(meta[step.key] !== undefined ? { meta: meta[step.key] } : {}) }))}
                stateLabels={{ done: requests("timeline.done"), current: requests("timeline.current"), upcoming: requests("timeline.upcoming") }}
              />
            </section>
          )}
        </div>
        <aside className={requestStyles.side} aria-labelledby="visit-team-title">
          <section className={`${ui.card} ${styles.section}`}>
            <h2 id="visit-team-title" className="text-title-s">
              {t("visit.team")}
            </h2>
            {visit.providers.length === 0 ? (
              <p className={`text-body-m ${styles.secondary}`}>{t("visits.assigning")}</p>
            ) : (
              <ul className={orderStyles.team}>
                {visit.providers.map((provider, index) => (
                  <li key={index} className={orderStyles.member}>
                    <Avatar name={provider.firstName} {...(provider.photoUrl !== undefined ? { photoUrl: provider.photoUrl } : {})} size="medium" />
                    <span>
                      <span className={`text-label-l ${orderStyles.block}`}>{provider.firstName}</span>
                      <span className={`text-body-s ${styles.secondary}`}>{t(`providerRole.${provider.role}`)}</span>
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </aside>
      </div>
    </>
  );
}

/** Rating aspect codes the website has names for (fulfilment.yaml RatingAspectCode examples). */
const KNOWN_ASPECTS = new Set(["punctuality", "quality", "conduct"]);

/**
 * The aspect's name in the language. OPEN-QUESTION (fulfilment.yaml RatingAspectCode, Q11): the
 * contract says clients show the aspect's name in the customer's language, but no operation gives
 * the names of a market's aspects. Placeholder: the website names the contract's example codes
 * and shows any other code as it is (Follow-ups).
 */
export function aspectName(locale: Locale, code: string): string {
  const t = createTranslator(locale, "websiteOrders");
  return KNOWN_ASPECTS.has(code) ? t(`rating.aspect.${code as "punctuality" | "quality" | "conduct"}`) : code;
}

/** Figma "Rate the visit / Aspects" (30:2933): stars overall and per aspect, and optional feedback. */
export function RateVisitView({ locale, visit, display, form }: { locale: Locale; visit: CustomerVisit; display: DisplayPreferences; form: ReactNode }) {
  const t = createTranslator(locale, "websiteOrders");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const when = visitWhen(locale, visit, display);
  const lead = visit.providers.find((provider) => provider.role === "LEAD") ?? visit.providers[0];
  return (
    <>
      <Breadcrumbs
        label={requests("breadcrumbs")}
        crumbs={[
          { label: account("overview.title"), href: `/${locale}/account` },
          { label: t("orders.title"), href: `/${locale}/account/orders` },
          { label: t("visit.crumb"), href: `/${locale}/account/visits/${visit.occurrenceId}` },
          { label: t("rating.crumb") },
        ]}
      />
      <div className={requestStyles.heading}>
        <h1 className="text-title-l">{t("rating.title")}</h1>
        <p className={`text-body-m ${styles.secondary}`}>
          {lead === undefined ? `${when.date}, ${when.time}` : t("rating.subtitle", { name: lead.firstName, date: when.date })}
        </p>
      </div>
      {visit.rating.rated ? (
        <Notice tone="success">{t("rating.thanks")}</Notice>
      ) : !visit.rating.canRate ? (
        <Notice tone="info">{t("rating.closed")}</Notice>
      ) : (
        <section className={`${ui.card} ${styles.section}`} aria-label={t("rating.title")}>
          {visit.rating.rateBy !== undefined && (
            <p className={`text-body-s ${styles.secondary}`}>
              {t("rating.rateBy", { when: requests("when.at", { date: instantDateText(locale, visit.rating.rateBy, visit.timeZone, display), time: instantTimeText(locale, visit.rating.rateBy, visit.timeZone, display) }) })}
            </p>
          )}
          {form}
        </section>
      )}
    </>
  );
}
