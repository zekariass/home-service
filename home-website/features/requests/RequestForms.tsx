"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";
import { useActionState, useEffect, useRef } from "react";

import { signInAgain } from "@/app/actions";
import { FocusTarget } from "@/components/ui/FocusTarget";
import { FieldError, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { formatMoney } from "@/lib/format/money";
import { instantDateText, instantTimeText, type DisplayPreferences } from "@/lib/format/when";

import { acceptOffer, rejectOffer, replyToClarification, withdrawRequest } from "./actions";
import { IDLE_ACCEPT_FORM, IDLE_BOOKING_FORM, REASON_MAX_LENGTH, REPLY_MAX_LENGTH, type BookingFormState } from "./outcome";
import requestStyles from "./Requests.module.css";

/*
 * The forms of the request and offer pages. Each works without JavaScript (a server action posts
 * the form); with it, the result replaces the form without a reload and the focus moves to it.
 */

/** What went wrong, as a notice; the session-ended notice offers to sign in again. */
function ActionNotice({ locale, state, returnTo }: { locale: Locale; state: BookingFormState; returnTo: string }) {
  const t = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  if (state.error === null || (state.error === "invalid" && state.fieldError !== null)) return null;
  if (state.error === "sessionEnded") {
    return (
      <FocusTarget focusKey={state.attempt}>
        <Notice tone="warning" title={account("session.expiredTitle")} role="alert">
          <p>{account("session.expired")}</p>
          <input type="hidden" name="returnTo" value={returnTo} />
          <button type="submit" formAction={signInAgain} className={buttonClass("secondary")}>
            {account("session.signInAgain")}
          </button>
        </Notice>
      </FocusTarget>
    );
  }
  const message = (() => {
    switch (state.error) {
      case "stateChanged":
        return t("errors.stateChanged");
      case "concurrentChange":
        return t("errors.concurrentChange");
      case "unavailable":
        return state.minutes === null ? t("errors.unavailable") : t("errors.unavailableMinutes", { minutes: state.minutes });
      case "unknownOutcome":
        return t("errors.unknownOutcome");
      case "notFound":
        return t("errors.notFound");
      case "tooManyRequests":
        return state.minutes === null ? t("errors.tooManyRequests") : t("errors.tooManyRequestsMinutes", { minutes: state.minutes });
      case "invalid":
      case "generic":
        return t("errors.generic");
    }
  })();
  return (
    <FocusTarget focusKey={state.attempt}>
      <Notice tone="danger" role="alert">
        <p>{message}</p>
        {state.reference !== null && <p className="text-body-s">{t("errors.reference", { reference: state.reference })}</p>}
      </Notice>
    </FocusTarget>
  );
}

function fieldMessage(locale: Locale, problem: BookingFormState["fieldError"], maxLength: number): string | null {
  const t = createTranslator(locale, "websiteRequests");
  switch (problem) {
    case null:
      return null;
    case "required":
      return t("form.required");
    case "tooLong":
      return t("form.tooLong", { maxLength });
    case "invalid":
      return t("form.invalid");
  }
}

/** A text box with its label, hint and error. */
function TextArea({ id, name, label, hint, maxLength, state, locale, required }: { id: string; name: string; label: string; hint?: string; maxLength: number; state: BookingFormState; locale: Locale; required?: boolean }) {
  const error = fieldMessage(locale, state.fieldError, maxLength);
  const ref = useRef<HTMLTextAreaElement>(null);
  // A field error moves the focus to the field, so the customer can correct it at once.
  useEffect(() => {
    if (state.fieldError !== null) ref.current?.focus();
  }, [state.attempt, state.fieldError]);
  const described = [hint !== undefined ? `${id}-hint` : null, error !== null ? `${id}-error` : null].filter(Boolean).join(" ");
  return (
    <div className={ui.field}>
      <label htmlFor={id} className={`text-label-l ${ui.label}`}>
        {label}
      </label>
      {hint !== undefined && (
        <p id={`${id}-hint`} className={`text-body-s ${ui.hint}`}>
          {hint}
        </p>
      )}
      <textarea
        ref={ref}
        id={id}
        name={name}
        rows={4}
        maxLength={maxLength}
        required={required}
        defaultValue={state.text}
        key={state.attempt}
        className={`text-body-l ${ui.input} ${requestStyles.textarea}`}
        aria-invalid={error !== null}
        aria-describedby={described === "" ? undefined : described}
      />
      {error !== null && <FieldError id={`${id}-error`}>{error}</FieldError>}
    </div>
  );
}

/** Withdraws the request, after the customer opened the confirmation (Figma "Request status" secondary action). */
export function WithdrawForm({ locale, requestId, lockVersion }: { locale: Locale; requestId: string; lockVersion: number }) {
  const t = createTranslator(locale, "websiteRequests");
  const [state, action, pending] = useActionState(withdrawRequest, IDLE_BOOKING_FORM);
  return (
    <details className={styles.confirm} open={state.error !== null}>
      <summary className={buttonClass("tertiary")}>{t("withdraw.open")}</summary>
      <form action={action} className={styles.form}>
        <input type="hidden" name="locale" value={locale} />
        <input type="hidden" name="requestId" value={requestId} />
        <input type="hidden" name="lockVersion" value={lockVersion} />
        <p className="text-body-m">{t("withdraw.confirm")}</p>
        <ActionNotice locale={locale} state={state} returnTo={`/${locale}/account/requests/${requestId}`} />
        <TextArea id="withdraw-reason" name="reason" label={t("withdraw.reason")} hint={t("form.optional")} maxLength={REASON_MAX_LENGTH} state={state} locale={locale} />
        <div className={styles.actions}>
          <button type="submit" className={buttonClass("danger")} disabled={pending} aria-disabled={pending}>
            {t("withdraw.submit")}
          </button>
        </div>
      </form>
    </details>
  );
}

/** The customer's reply to the operator's clarification question. */
export function ClarificationForm({ locale, requestId, lockVersion }: { locale: Locale; requestId: string; lockVersion: number }) {
  const t = createTranslator(locale, "websiteRequests");
  const [state, action, pending] = useActionState(replyToClarification, IDLE_BOOKING_FORM);
  return (
    <form action={action} className={styles.form}>
      <input type="hidden" name="locale" value={locale} />
      <input type="hidden" name="requestId" value={requestId} />
      <input type="hidden" name="lockVersion" value={lockVersion} />
      <ActionNotice locale={locale} state={state} returnTo={`/${locale}/account/requests/${requestId}`} />
      <TextArea id="clarification-reply" name="message" label={t("clarification.reply")} hint={t("form.noPersonalDetails")} maxLength={REPLY_MAX_LENGTH} state={state} locale={locale} required />
      <div className={styles.actions}>
        <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
          {t("clarification.send")}
        </button>
      </div>
    </form>
  );
}

/**
 * Accept and reject for the version shown. After acceptance: the order's reference, the first
 * invoice's balance and the payment deadline, all as the API sent them (never calculated here).
 */
export function OfferDecision({
  locale,
  offerId,
  offerVersion,
  timeZone,
  display,
}: {
  locale: Locale;
  offerId: string;
  offerVersion: number;
  timeZone: string;
  display: DisplayPreferences;
}) {
  const t = createTranslator(locale, "websiteRequests");
  const [accepted, accept, accepting] = useActionState(acceptOffer, IDLE_ACCEPT_FORM);
  const [rejected, reject, rejecting] = useActionState(rejectOffer, IDLE_BOOKING_FORM);
  const returnTo = `/${locale}/account/offers/${offerId}`;
  const acceptance = accepted.acceptance;
  if (acceptance !== null) {
    const due = { date: instantDateText(locale, acceptance.paymentDueBy, timeZone, display), time: instantTimeText(locale, acceptance.paymentDueBy, timeZone, display) };
    return (
      <FocusTarget focusKey={accepted.attempt}>
        <section className={`${ui.card} ${requestStyles.panel}`} aria-labelledby="accepted-title">
          <Notice tone="success" role="status">
            <p id="accepted-title" className="text-label-l">
              {t("accept.done", { reference: acceptance.agreement.reference })}
            </p>
          </Notice>
          <p className="text-body-m">{t("accept.payBy", { amount: formatMoney(locale, acceptance.invoice.balance), date: due.date, time: due.time })}</p>
          {acceptance.invoice.number !== undefined && <p className={`text-body-s ${styles.secondary}`}>{t("accept.invoice", { number: acceptance.invoice.number })}</p>}
          <p className={`text-body-s ${styles.secondary}`}>{t("accept.confirmedOncePaid")}</p>
          <Link href={`/${locale}/account/orders/${acceptance.agreement.id}`} className={buttonClass("primary", { fullWidth: true })}>
            {t("accept.viewOrder")}
          </Link>
        </section>
      </FocusTarget>
    );
  }
  const busy = accepting || rejecting;
  return (
    <div className={requestStyles.decision}>
      <form action={accept} className={requestStyles.decision}>
        <input type="hidden" name="locale" value={locale} />
        <input type="hidden" name="offerId" value={offerId} />
        <input type="hidden" name="offerVersion" value={offerVersion} />
        <ActionNotice locale={locale} state={accepted} returnTo={returnTo} />
        <button type="submit" className={buttonClass("primary", { fullWidth: true })} disabled={busy} aria-disabled={busy}>
          {t("accept.submit")}
        </button>
      </form>
      <details className={styles.confirm} open={rejected.error !== null}>
        <summary className={`${buttonClass("tertiary", { fullWidth: true })}`}>{t("reject.open")}</summary>
        <form action={reject} className={styles.form}>
          <input type="hidden" name="locale" value={locale} />
          <input type="hidden" name="offerId" value={offerId} />
          <input type="hidden" name="offerVersion" value={offerVersion} />
          <p className="text-body-m">{t("reject.explain")}</p>
          <ActionNotice locale={locale} state={rejected} returnTo={returnTo} />
          <TextArea id="reject-reason" name="reason" label={t("reject.reason")} hint={t("reject.reasonHint")} maxLength={REASON_MAX_LENGTH} state={rejected} locale={locale} />
          <button type="submit" className={buttonClass("secondary")} disabled={busy} aria-disabled={busy}>
            {t("reject.submit")}
          </button>
        </form>
      </details>
    </div>
  );
}
