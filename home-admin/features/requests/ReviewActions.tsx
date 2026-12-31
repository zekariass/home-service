"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";

import { ActionForm, type ServerAction } from "./ActionForm";
import { LIMITS } from "./commands";
import styles from "./requests.module.css";
import { errorsAt, FieldError } from "./ui";

export interface ReviewActionsProps {
  readonly locale: Locale;
  readonly market: string;
  readonly requestId: string;
  readonly lockVersion: number;
  /** The request awaits the customer's clarification: starting the review resumes it. */
  readonly resuming: boolean;
  /** Which review actions the request's status allows and the staff member may take. */
  readonly offered: { readonly startReview: boolean; readonly requestClarification: boolean; readonly decline: boolean };
  readonly actions: { readonly startReview: ServerAction; readonly requestClarification: ServerAction; readonly decline: ServerAction };
}

/**
 * The review actions of a request (booking.yaml startRequestReview, requestClarification,
 * declineRequest): start or resume the review, ask the customer a question, or decline. Each form
 * carries the request's lockVersion and the page's market.
 */
export function ReviewActions({ locale, market, requestId, lockVersion, resuming, offered, actions }: ReviewActionsProps) {
  const t = createTranslator(locale, "adminRequests");
  if (!offered.startReview && !offered.requestClarification && !offered.decline) return null;
  const hidden = { market, requestId, lockVersion };
  return (
    <section className={styles.card} aria-labelledby="review-actions-title">
      <h2 id="review-actions-title" className="text-title-s">
        {t("review.title")}
      </h2>
      {offered.startReview ? (
        <ActionForm action={actions.startReview} hidden={hidden}>
          {({ pending }) => (
            <>
              <p className={`text-body-s ${styles.secondary}`}>{resuming ? t("review.resumeHint") : t("review.startHint")}</p>
              <div>
                <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
                  {resuming ? t("review.resume") : t("review.start")}
                </button>
              </div>
            </>
          )}
        </ActionForm>
      ) : null}
      {offered.requestClarification ? (
        <details className={styles.details}>
          <summary className="text-label-l">{t("clarification.open")}</summary>
          <ActionForm action={actions.requestClarification} hidden={hidden}>
            {({ pending, outcome }) => {
              const errors = errorsAt(outcome, "/message");
              return (
                <>
                  <div className={styles.field}>
                    <label htmlFor="clarification-message" className="text-label-m">
                      {t("clarification.message")}
                    </label>
                    <textarea
                      id="clarification-message"
                      name="message"
                      required
                      maxLength={LIMITS.clarification}
                      className={`text-body-m ${styles.textarea}`}
                      aria-invalid={errors.length > 0 ? true : undefined}
                      aria-describedby={errors.length > 0 ? "clarification-message-error" : "clarification-message-hint"}
                    />
                    <p id="clarification-message-hint" className={`text-body-s ${styles.secondary}`}>
                      {t("clarification.hint")}
                    </p>
                    <FieldError locale={locale} id="clarification-message-error" errors={errors} />
                  </div>
                  <div>
                    <button type="submit" className={`text-label-l ${styles.buttonSecondary}`} disabled={pending}>
                      {t("clarification.send")}
                    </button>
                  </div>
                </>
              );
            }}
          </ActionForm>
        </details>
      ) : null}
      {offered.decline ? (
        <details className={styles.details}>
          <summary className="text-label-l">{t("decline.open")}</summary>
          <ActionForm action={actions.decline} hidden={hidden}>
            {({ pending, outcome }) => {
              const errors = errorsAt(outcome, "/reason");
              return (
                <>
                  <div className={styles.field}>
                    <label htmlFor="decline-reason" className="text-label-m">
                      {t("decline.reason")}
                    </label>
                    <textarea
                      id="decline-reason"
                      name="reason"
                      required
                      maxLength={LIMITS.reason}
                      className={`text-body-m ${styles.textarea}`}
                      aria-invalid={errors.length > 0 ? true : undefined}
                      aria-describedby={errors.length > 0 ? "decline-reason-error" : "decline-reason-hint"}
                    />
                    <p id="decline-reason-hint" className={`text-body-s ${styles.secondary}`}>
                      {t("decline.hint")}
                    </p>
                    <FieldError locale={locale} id="decline-reason-error" errors={errors} />
                  </div>
                  <div>
                    <button type="submit" className={`text-label-l ${styles.buttonDanger}`} disabled={pending}>
                      {t("decline.submit")}
                    </button>
                  </div>
                </>
              );
            }}
          </ActionForm>
        </details>
      ) : null}
    </section>
  );
}
