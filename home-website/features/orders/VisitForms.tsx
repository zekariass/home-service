"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import { useActionState, useEffect, useRef } from "react";

import { signInAgain } from "@/app/actions";
import { FocusTarget } from "@/components/ui/FocusTarget";
import { FieldError, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import { IDLE_BOOKING_FORM } from "@/features/requests/outcome";
import requestStyles from "@/features/requests/Requests.module.css";

import { confirmVisitCompletion, rateVisit } from "./actions";
import orderStyles from "./Orders.module.css";
import { FEEDBACK_MAX_LENGTH, IDLE_RATING_FORM, SCORES, showsRatingNotice, type RatingError, type RatingFieldError } from "./rating";

export function ErrorNotice({ locale, error, reference, attempt, returnTo }: { locale: Locale; error: RatingError | null; reference: string | null; attempt: number; returnTo: string }) {
  const t = createTranslator(locale, "websiteOrders");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  if (error === null) return null;
  if (error === "sessionEnded") {
    return (
      <FocusTarget focusKey={attempt}>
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
  const message =
    error === "stateChanged"
      ? t("errors.stateChanged")
      : error === "concurrentChange"
        ? requests("errors.concurrentChange")
        : error === "unknownOutcome"
          ? t("errors.unknownOutcome")
          : error === "notFound"
            ? requests("errors.notFound")
            : error === "tooManyRequests"
              ? requests("errors.tooManyRequests")
              : error === "invalid"
                ? t("errors.invalid")
                : error === "keyReused"
                  ? t("errors.keyReused")
                  : t("errors.generic");
  return (
    <FocusTarget focusKey={attempt}>
      <Notice tone="danger" role="alert">
        <p>{message}</p>
        {reference !== null && <p className="text-body-s">{requests("errors.reference", { reference })}</p>}
      </Notice>
    </FocusTarget>
  );
}

/** "Confirm it was done" on a completed visit (fulfilment.yaml confirmMyVisitCompletion). */
export function ConfirmCompletionForm({ locale, occurrenceId }: { locale: Locale; occurrenceId: string }) {
  const t = createTranslator(locale, "websiteOrders");
  const [state, action, pending] = useActionState(confirmVisitCompletion, IDLE_BOOKING_FORM);
  return (
    <form action={action} className={styles.form}>
      <input type="hidden" name="locale" value={locale} />
      <input type="hidden" name="occurrenceId" value={occurrenceId} />
      <ErrorNotice locale={locale} error={state.error} reference={state.reference} attempt={state.attempt} returnTo={`/${locale}/account/visits/${occurrenceId}`} />
      <div className={styles.actions}>
        <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
          {t("completion.confirm")}
        </button>
      </div>
    </form>
  );
}

function ratingFieldMessage(locale: Locale, error: RatingFieldError | undefined): string | null {
  const t = createTranslator(locale, "websiteOrders");
  switch (error) {
    case undefined:
      return null;
    case "overallRequired":
      return t("rating.overallRequired");
    case "feedbackTooLong":
      return t("rating.feedbackTooLong", { maxLength: FEEDBACK_MAX_LENGTH });
    case "feedbackInvalid":
      return t("rating.feedbackInvalid");
  }
}

/** One score from 1 to 5 as a group of radio buttons, drawn as stars (Figma "Rate the visit" 30:2933). */
function StarGroup({ locale, name, legend, value, error, errorId }: { locale: Locale; name: string; legend: string; value: string | undefined; error: string | null; errorId: string }) {
  const t = createTranslator(locale, "websiteOrders");
  return (
    <fieldset className={orderStyles.stars} aria-describedby={error !== null ? errorId : undefined} data-invalid={error !== null ? "true" : undefined}>
      <legend className="text-label-l">{legend}</legend>
      <div className={orderStyles.starRow}>
        {SCORES.map((score) => (
          <label key={score} className={orderStyles.star}>
            <input type="radio" name={name} value={score} defaultChecked={value === String(score)} className={orderStyles.starInput} />
            <span className={orderStyles.starShape} aria-hidden="true" />
            <span className="visually-hidden">{t("rating.score", { score })}</span>
          </label>
        ))}
      </div>
      {error !== null && <FieldError id={errorId}>{error}</FieldError>}
    </fieldset>
  );
}

/**
 * The rating form. One Idempotency-Key per page shown (`initialKey`), so pressing twice or sending
 * again after a lost answer rates once; the action gives a new key when the API refused the last.
 */
export function RateVisitForm({ locale, occurrenceId, aspects, initialKey }: { locale: Locale; occurrenceId: string; aspects: readonly { readonly code: string; readonly name: string }[]; initialKey: string }) {
  const t = createTranslator(locale, "websiteOrders");
  const [state, action, pending] = useActionState(rateVisit, IDLE_RATING_FORM);
  const overallError = ratingFieldMessage(locale, state.fieldErrors.overall);
  const feedbackError = ratingFieldMessage(locale, state.fieldErrors.feedback);
  const firstInvalid = useRef<HTMLDivElement>(null);
  // A field error moves the focus to the first field to correct.
  useEffect(() => {
    if (Object.keys(state.fieldErrors).length > 0) firstInvalid.current?.querySelector<HTMLElement>("fieldset[data-invalid] input, textarea[aria-invalid='true']")?.focus();
  }, [state.attempt, state.fieldErrors]);
  return (
    <form action={action} className={styles.form}>
      <input type="hidden" name="locale" value={locale} />
      <input type="hidden" name="occurrenceId" value={occurrenceId} />
      <input type="hidden" name="idempotencyKey" value={state.idempotencyKey ?? initialKey} />
      {showsRatingNotice(state) && (
        <ErrorNotice locale={locale} error={state.error} reference={state.reference} attempt={state.attempt} returnTo={`/${locale}/account/visits/${occurrenceId}/rate`} />
      )}
      <div ref={firstInvalid} className={styles.form} key={state.attempt}>
        <StarGroup locale={locale} name="overall" legend={t("rating.overall")} value={state.inputs.overall} error={overallError} errorId="rating-overall-error" />
        {aspects.map((aspect) => (
          <StarGroup key={aspect.code} locale={locale} name={`aspect.${aspect.code}`} legend={aspect.name} value={state.inputs[`aspect.${aspect.code}`]} error={null} errorId={`rating-${aspect.code}-error`} />
        ))}
        <div className={ui.field}>
          <label htmlFor="rating-feedback" className={`text-label-l ${ui.label}`}>
            {t("rating.feedback")}
          </label>
          <p id="rating-feedback-hint" className={`text-body-s ${ui.hint}`}>
            {t("rating.feedbackHint")}
          </p>
          <textarea
            id="rating-feedback"
            name="feedback"
            rows={4}
            maxLength={FEEDBACK_MAX_LENGTH}
            defaultValue={state.inputs.feedback ?? ""}
            className={`text-body-l ${ui.input} ${requestStyles.textarea}`}
            aria-invalid={feedbackError !== null}
            aria-describedby={feedbackError !== null ? "rating-feedback-hint rating-feedback-error" : "rating-feedback-hint"}
          />
          {feedbackError !== null && <FieldError id="rating-feedback-error">{feedbackError}</FieldError>}
        </div>
      </div>
      <div className={styles.actions}>
        <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
          {t("rating.submit")}
        </button>
      </div>
    </form>
  );
}
