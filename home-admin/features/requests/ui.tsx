import { createTranslator, type Locale } from "@home-service/i18n/admin";
import type { ReactNode } from "react";

import { Icon } from "@/components/Icon";
import { Banner, Money, pickLabel, StatusChip, type Tone } from "@/features/catalogue/ui";

import type { AdminOfferPrice, InputError, OfferStatus, RequestStatus } from "./api";
import type { ActionOutcome } from "./outcome";
import styles from "./requests.module.css";
import { slaLabel, type DeadlineKind, type SlaState } from "./sla";

/*
 * Small presentational pieces of the screens, plain components without hooks, so both server and
 * client components use them and the tests render them to static HTML. The status chip, banner and
 * money display are the console's (features/catalogue/ui.tsx, P0.29c).
 */

/** Tones from the Status chip component's note: neutral draft, warning awaiting, brand active, success done, danger failed. */
const REQUEST_TONE: Record<RequestStatus, Tone> = {
  DRAFT: "neutral",
  SUBMITTED: "neutral",
  UNDER_REVIEW: "warning",
  CLARIFICATION_REQUIRED: "warning",
  SHORTLISTING: "warning",
  MEET_AND_GREET: "warning",
  OFFERED: "brand",
  ACCEPTED: "success",
  WITHDRAWN: "neutral",
  DECLINED: "danger",
  EXPIRED: "danger",
};

const OFFER_TONE: Record<OfferStatus, Tone> = {
  DRAFT: "neutral",
  SENT: "brand",
  ACCEPTED: "success",
  REJECTED: "danger",
  EXPIRED: "danger",
  WITHDRAWN: "neutral",
  SUPERSEDED: "neutral",
};

export function RequestStatusChip({ locale, status }: { locale: Locale; status: RequestStatus }) {
  const t = createTranslator(locale, "adminRequests");
  return <StatusChip tone={REQUEST_TONE[status]} label={t("status.request", { status })} />;
}

export function OfferStatusChip({ locale, status, version }: { locale: Locale; status: OfferStatus; version: number }) {
  const t = createTranslator(locale, "adminRequests");
  return <StatusChip tone={OFFER_TONE[status]} label={t("status.offer", { status, version })} />;
}

/**
 * SLA timer chip (Components, node 12:208): the time left, or how long it has been breached, in
 * words and with an icon, so the state never rests on colour alone.
 */
export function SlaChip({ locale, kind, state }: { locale: Locale; kind: DeadlineKind; state: SlaState }) {
  const label = slaLabel(locale, kind, state);
  if (state.state === "none") return <span className={`text-label-s ${styles.slaNone}`}>{label}</span>;
  const breached = state.state === "breached";
  return (
    <span className={`text-label-s ${styles.sla} ${breached ? styles.slaBreached : styles.slaOnTrack}`}>
      <Icon name={breached ? "alert-circle-on-brand" : "clock-success"} size={14} />
      {label}
    </span>
  );
}

/** The form fields the API's and the console's JSON pointers name, for messages in words. */
const FIELDS: Readonly<Record<string, string>> = {
  "/variantCode": "variantCode",
  "/agreementKind": "agreementKind",
  "/schedule": "schedule",
  "/schedule/type": "scheduleType",
  "/schedule/date": "date",
  "/schedule/startTime": "startTime",
  "/schedule/durationMinutes": "durationMinutes",
  "/schedule/startsOn": "startsOn",
  "/schedule/endsOn": "endsOn",
  "/schedule/days": "days",
  "/schedule/intervalWeeks": "intervalWeeks",
  "/conditions": "conditions",
  "/providerArrangement": "providerArrangement",
  "/providerArrangement/kind": "providerArrangement",
  "/providerArrangement/providerId": "providerId",
  "/messageToCustomer": "messageToCustomer",
  "/message": "message",
  "/reason": "reason",
};

/** The field a pointer names, in words ("Start time"); a pointer the console does not know stays as it is. */
export function fieldName(locale: Locale, pointer: string): string {
  const field = FIELDS[pointer] ?? (pointer.startsWith("/answerChanges") || pointer.startsWith("/form") ? "answers" : undefined);
  return field === undefined ? pointer : createTranslator(locale, "adminRequests")("field.name", { field });
}

/** One field problem, from the API (`errors`, with a pointer) or from the console, in words. */
export function fieldErrorText(locale: Locale, error: InputError): string {
  return createTranslator(locale, "adminRequests")("fieldError.message", { code: error.code, pointer: fieldName(locale, error.pointer) });
}

/** The field problems of one pointer, for the field's own error text. */
export function errorsAt(outcome: ActionOutcome, pointer: string): readonly InputError[] {
  return outcome.status === "failed" ? outcome.errors.filter((error) => error.pointer === pointer || error.pointer.startsWith(`${pointer}/`)) : [];
}

/** A field's error text under it, referenced by the field's `aria-describedby`. */
export function FieldError({ locale, id, errors }: { locale: Locale; id: string; errors: readonly InputError[] }) {
  if (errors.length === 0) return null;
  return (
    <p id={id} className={`text-body-s ${styles.fieldError}`}>
      {errors.map((error) => fieldErrorText(locale, error)).join(" ")}
    </p>
  );
}

/**
 * The translated message for a refused action (problems.ts kinds), with every field problem and
 * the API's correlation ID as the reference to give support. The API's own `title` and `detail`
 * are developer-facing and never shown.
 */
export function ProblemBanner({ locale, outcome }: { locale: Locale; outcome: ActionOutcome }) {
  if (outcome.status !== "failed") return null;
  const t = createTranslator(locale, "adminRequests");
  return (
    <Banner tone="error" title={t("problem.title", { kind: outcome.kind })}>
      <p>{t("problem.body", { kind: outcome.kind })}</p>
      {outcome.errors.length === 0 ? null : (
        <ul className={styles.list}>
          {outcome.errors.map((error, index) => (
            <li key={`${error.pointer}-${index}`}>{fieldErrorText(locale, error)}</li>
          ))}
        </ul>
      )}
      {outcome.correlationId === null ? null : <p className="text-caption">{t("problem.reference", { reference: outcome.correlationId })}</p>}
    </Banner>
  );
}

/** A label and its value, as the rows of the frame's "What the customer asked for" card. */
export function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className={`text-body-m ${styles.factRow}`}>
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

/**
 * The price preview (review frame, "Price preview"): the lines and total of a version's price
 * snapshot, exactly as the backend calculated them (MoneyAmount strings, never parsed into a
 * floating-point number or added up here). A line derived from a withheld safeguarding answer
 * shows only its amount, under a generic label (booking.yaml AdminOfferPriceLine, Q21).
 */
export function PricePreview({ locale, id, price, heading, caption }: { locale: Locale; id: string; price: AdminOfferPrice; heading: ReactNode; caption?: ReactNode }) {
  const t = createTranslator(locale, "adminRequests");
  return (
    <section className={styles.previewCard} aria-labelledby={id}>
      <div className={styles.cardHead}>
        <h2 id={id} className="text-title-s">
          {heading}
        </h2>
        <StatusChip tone="brand" icon="check-brand-small" label={t("price.priceBook", { version: price.priceBook.version })} />
      </div>
      <ul className={styles.priceLines}>
        {price.lines.map((line, index) => {
          // A withheld line shows its generic label and amount only, whatever else a response
          // holds: its rule, labels, quantity, unit amount and percent could tell the answer.
          const withheld = line.withheld === true || line.labels === undefined;
          return (
            <li key={withheld ? `withheld-${index}` : `${line.rule}-${index}`} className={`text-body-m ${styles.priceLine}`}>
              <span className={styles.priceLabel}>
                <span>{withheld || line.labels === undefined ? t("price.withheldLine") : pickLabel(locale, line.labels) || line.rule}</span>
                {!withheld && line.quantity !== undefined && line.unitAmount !== undefined ? (
                  <span className="text-caption">
                    {t("price.quantity", { quantity: line.quantity })} <Money locale={locale} value={line.unitAmount} />
                  </span>
                ) : null}
                {!withheld && line.percent !== undefined ? <span className="text-caption">{t("price.percent", { percent: line.percent })}</span> : null}
                {line.informational ? <span className="text-caption">{t("price.informational")}</span> : null}
              </span>
              <span className={`text-label-l ${styles.numeric}`}>
                <Money locale={locale} value={line.amount} />
              </span>
            </li>
          );
        })}
        <li className={`${styles.priceLine} ${styles.priceTotal}`}>
          <span className="text-body-m">{t("price.total")}</span>
          <span className={`text-title-s ${styles.numeric}`}>
            <Money locale={locale} value={price.total} />
          </span>
        </li>
      </ul>
      {price.conditions.length === 0 ? null : (
        <p className={`text-body-s ${styles.secondary}`}>{t("price.conditions", { conditions: price.conditions.map((condition) => t("condition.label", { condition })).join(", ") })}</p>
      )}
      <p className={`text-caption ${styles.secondary}`}>{caption ?? t("price.engine")}</p>
    </section>
  );
}
