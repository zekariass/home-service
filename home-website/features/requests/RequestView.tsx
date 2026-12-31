import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Breadcrumbs, DetailRows, Timeline, type TimelineStep } from "@/components/ui/details";
import { FocusTarget } from "@/components/ui/FocusTarget";
import { Icon } from "@/components/ui/Icon";
import { Chip, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import type { CustomerRequest } from "@/lib/api/booking";
import type { CatalogueNames } from "@/lib/catalogue/server";
import { instantDateText, instantTimeText, remaining, type DisplayPreferences } from "@/lib/format/when";

import { canRespond, canWithdraw, REQUEST_STATUS_CHIP, requestSteps, showsOfferDue, type RequestStepKey } from "./model";
import type { RequestPageStatus } from "./outcome";
import { ClarificationForm, WithdrawForm } from "./RequestForms";
import requestStyles from "./Requests.module.css";
import { scheduleText, serviceText } from "./text";

const STEP_ORDER: readonly RequestStepKey[] = ["submitted", "review", "offer", "accept"];

/**
 * Figma "Customer web / Request status / Under review" (38:767): where the request is, when the
 * offer is due (the quote SLA, `offerExpectedBy`), the operator's question if there is one, and
 * what was asked for. The customer sees all their own answers (booking.yaml CustomerAnsweredForm:
 * nothing is withheld from them); showing the answers with the form's labels comes with the
 * service form pages (P1.A3), which render the form version.
 */
export function RequestView({
  locale,
  request,
  names,
  location,
  timeZone,
  display,
  now,
  status,
}: {
  locale: Locale;
  request: CustomerRequest;
  names: CatalogueNames;
  /** The service location in words, or null. */
  location: string | null;
  timeZone: string;
  display: DisplayPreferences;
  now: number;
  status: RequestPageStatus | null;
}) {
  const t = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const chip = REQUEST_STATUS_CHIP[request.status];
  const service = serviceText(names, request.serviceCode, request.variantCode);
  const at = (instant: string) => t("when.at", { date: instantDateText(locale, instant, timeZone, display), time: instantTimeText(locale, instant, timeZone, display) });
  const steps = requestSteps(request.status);
  const stepMeta: Partial<Record<RequestStepKey, string>> = {
    ...(request.submittedAt !== undefined ? { submitted: at(request.submittedAt) } : {}),
    ...(showsOfferDue(request) ? { offer: t("timeline.offerBy", { when: at(request.offerExpectedBy) }) } : {}),
  };
  const timeline: TimelineStep[] =
    steps === null ? [] : STEP_ORDER.map((key) => ({ key, state: steps[key], title: t(`timeline.${key}`), ...(stepMeta[key] !== undefined ? { meta: stepMeta[key] } : {}) }));
  const schedule = request.preferredSchedule === undefined ? null : scheduleText(locale, request.preferredSchedule, display);
  const left = showsOfferDue(request) ? remaining(request.offerExpectedBy, now) : null;
  const rows = [
    { label: t("details.service"), value: service },
    ...(schedule !== null ? [{ label: t("details.preferredTime"), value: `${schedule.when}, ${schedule.time}` }] : []),
    ...(location !== null ? [{ label: t("details.where"), value: location }] : []),
    ...(request.recipient?.type === "CONTACT" ? [{ label: t("details.recipient"), value: request.recipient.name }] : []),
    ...(request.customerNotes !== undefined ? [{ label: t("details.notes"), value: request.customerNotes }] : []),
  ];

  return (
    <>
      <Breadcrumbs
        label={t("breadcrumbs")}
        crumbs={[{ label: account("overview.title"), href: `/${locale}/account` }, { label: t("list.title"), href: `/${locale}/account/requests` }, { label: request.reference }]}
      />
      <div className={styles.pageHeader}>
        <div className={requestStyles.heading}>
          <h1 className="text-title-l">{service}</h1>
          <p className={`text-body-s ${styles.secondary}`}>{t("details.reference", { reference: request.reference })}</p>
        </div>
        <Chip tone={chip.tone} icon={chip.icon}>
          {t(`status.${request.status}`)}
        </Chip>
      </div>

      {status !== null && (
        <FocusTarget focusKey={status}>
          <Notice tone="success" role="status">
            {t(`pageStatus.${status}`)}
          </Notice>
        </FocusTarget>
      )}

      <div className={requestStyles.columns}>
        <div className={requestStyles.main}>
          {showsOfferDue(request) && (
            <section className={`${ui.card} ${requestStyles.sla}`} aria-labelledby="sla-title">
              <Icon name="clock-large" size={24} />
              <div>
                <h2 id="sla-title" className="text-title-s">
                  {t("sla.title", { when: at(request.offerExpectedBy) })}
                </h2>
                <p className={`text-body-m ${styles.secondary}`}>
                  {left === null ? t("sla.soon") : t("sla.left", { hours: left.hours, minutes: left.minutes })}
                </p>
              </div>
            </section>
          )}

          {canRespond(request) && request.clarification !== undefined && (
            <section className={`${ui.card} ${styles.section}`} aria-labelledby="clarification-title">
              <h2 id="clarification-title" className="text-title-s">
                {t("clarification.title")}
              </h2>
              <blockquote className={`text-body-m ${requestStyles.quote}`}>{request.clarification.message}</blockquote>
              <ClarificationForm locale={locale} requestId={request.id} lockVersion={request.lockVersion} />
            </section>
          )}

          {request.clarification?.response !== undefined && (
            <section className={`${ui.card} ${styles.section}`} aria-labelledby="clarification-done-title">
              <h2 id="clarification-done-title" className="text-title-s">
                {t("clarification.answered")}
              </h2>
              <blockquote className={`text-body-m ${requestStyles.quote}`}>{request.clarification.message}</blockquote>
              <p className="text-body-m">{request.clarification.response}</p>
            </section>
          )}

          {request.currentOfferId !== undefined && (request.status === "OFFERED" || request.status === "ACCEPTED" || request.status === "EXPIRED") && (
            <Notice tone={request.status === "OFFERED" ? "info" : request.status === "ACCEPTED" ? "success" : "warning"} title={t(`offerNotice.${request.status}`)}>
              <Link href={`/${locale}/account/offers/${request.currentOfferId}`} className={buttonClass("secondary")}>
                {t("offerNotice.view")}
              </Link>
            </Notice>
          )}

          {request.status === "DRAFT" && <Notice tone="info">{t("draft.body")}</Notice>}
          {request.status === "DECLINED" && <Notice tone="danger">{t("declined.body")}</Notice>}

          {timeline.length > 0 && (
            <section className={`${ui.card} ${styles.section}`} aria-labelledby="progress-title">
              <h2 id="progress-title" className="text-title-s">
                {t("timeline.title")}
              </h2>
              <Timeline label={t("timeline.title")} steps={timeline} stateLabels={{ done: t("timeline.done"), current: t("timeline.current"), upcoming: t("timeline.upcoming") }} />
            </section>
          )}
        </div>

        <aside className={requestStyles.side} aria-labelledby="request-summary-title">
          <section className={`${ui.card} ${styles.section}`}>
            <h2 id="request-summary-title" className="text-title-s">
              {t("details.title")}
            </h2>
            <DetailRows rows={rows} />
          </section>
          {canWithdraw(request.status) && <WithdrawForm locale={locale} requestId={request.id} lockVersion={request.lockVersion} />}
        </aside>
      </div>
    </>
  );
}
