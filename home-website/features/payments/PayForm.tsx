"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import { useActionState, useEffect, useRef } from "react";

import { signInAgain } from "@/app/actions";
import { FocusTarget } from "@/components/ui/FocusTarget";
import { Icon } from "@/components/ui/Icon";
import { FieldError, Notice, buttonClass, ui } from "@/components/ui/ui";
import type { EarlierAttempt } from "@/lib/api/http";
import { formatMoney, type MoneyAmount } from "@/lib/format/money";

import { hasFieldErrors, IDLE_PAY_FORM, PHONE_INPUT_MAX_LENGTH, retryMinutes, type PayFieldErrors, type PayFormState, type PayMethodGroupOption, type PaymentError } from "./model";
import styles from "./Payments.module.css";

type PayAction = (state: PayFormState, formData: FormData) => Promise<PayFormState>;

function errorMessage(locale: Locale, error: PaymentError, state: PayFormState): string {
  const t = createTranslator(locale, "websitePayments");
  switch (error) {
    case "unknownOutcome":
      return t("errors.unknownOutcome");
    case "gatewayUnavailable":
      return state.retryAfterSeconds === null ? t("errors.gatewayUnavailable") : t("errors.gatewayUnavailableRetry", { seconds: state.retryAfterSeconds });
    case "requestInProgress":
      return t("errors.requestInProgress");
    case "keyReused":
      return t("errors.keyReused");
    case "concurrentChange":
      return t("errors.concurrentChange");
    case "tooManyRequests": {
      const minutes = retryMinutes(state.retryAfterSeconds);
      return minutes === null ? t("errors.tooManyRequests") : t("errors.tooManyRequestsRetry", { minutes });
    }
    case "notFound":
      return t("errors.notFound");
    case "linkExpired":
      return t("errors.linkExpired");
    case "linkInvalid":
      return t("errors.linkInvalid");
    case "invalid":
      return t("errors.invalid");
    default:
      return t("errors.generic");
  }
}

function fieldMessage(locale: Locale, errors: PayFieldErrors): { readonly method: string | null; readonly phone: string | null } {
  const t = createTranslator(locale, "websitePayments");
  return {
    method: errors.method === undefined ? null : t(`fields.${errors.method}`),
    phone: errors.phone === undefined ? null : t(`fields.${errors.phone}`),
  };
}

/** The earlier requests a 409 earlier-payment-awaiting named, by method name and where they were started. */
function earlierText(locale: Locale, earlier: readonly EarlierAttempt[], names: Readonly<Record<string, string>>): string {
  const t = createTranslator(locale, "websitePayments");
  return earlier.map((attempt) => t(attempt.channel === "PAYMENT_LINK" ? "earlier.fromLink" : "earlier.fromAccount", { method: names[attempt.method] ?? attempt.method })).join(", ");
}

/**
 * The method choice and the start of a payment (Figma "Choose method" 41:61, "Checkout" 38:1012).
 * A plain form posting to a server action: it works without JavaScript (progressive enhancement),
 * and with it the page stays and the focus moves to what happened. Shared by the signed-in
 * checkout (P1.W1c) and the payment-link checkout (P1.D3), which pass their own action and hidden
 * fields. The amount is the API's `amountToPay`, shown and sent back as it came (no arithmetic).
 *
 * One Idempotency-Key per page shown (`initialKey`); the action says when the next submission keeps
 * it (a lost answer, a 503, a request still being handled, the earlier-payment warning), and then
 * the form shows the same request read-only, so the retry has exactly the same body.
 */
export function PayForm({
  locale,
  action,
  hidden,
  groups,
  amountToPay,
  initialKey,
  defaultMethod,
  defaultPhone,
  returnTo,
  restartHref,
  signInAgainOnSessionEnd = true,
  initialState = IDLE_PAY_FORM,
}: {
  locale: Locale;
  action: PayAction;
  hidden: Readonly<Record<string, string>>;
  groups: readonly PayMethodGroupOption[];
  amountToPay: MoneyAmount;
  initialKey: string;
  defaultMethod: string | null;
  defaultPhone: string;
  /** Where sign-in returns to, when the session ended meanwhile. */
  returnTo: string;
  /** The checkout page again, with a new key: "Start again" after a locked request. */
  restartHref: string;
  signInAgainOnSessionEnd?: boolean;
  /** The state before the first submission: IDLE_PAY_FORM, except in tests of the later states. */
  initialState?: PayFormState;
}) {
  const t = createTranslator(locale, "websitePayments");
  const account = createTranslator(locale, "websiteAccount");
  const [state, formAction, pending] = useActionState(action, initialState);
  const methods = groups.flatMap((group) => group.methods);
  const names = Object.fromEntries(methods.map((method) => [method.code, method.name]));
  const phoneMethods = methods.filter((method) => method.requiresPhoneNumber).map((method) => method.code);
  const selected = state.inputs.method !== "" ? state.inputs.method : (defaultMethod ?? "");
  const phone = state.attempt > 0 ? state.inputs.phone : defaultPhone;
  const fields = fieldMessage(locale, state.fieldErrors);
  const amount = formatMoney(locale, amountToPay);
  const fieldsRef = useRef<HTMLDivElement>(null);
  // A field error moves the focus to the first field to correct.
  useEffect(() => {
    if (hasFieldErrors(state)) fieldsRef.current?.querySelector<HTMLElement>("fieldset[data-invalid] input:checked, fieldset[data-invalid] input, input[aria-invalid='true']")?.focus();
  }, [state]);

  const common = (
    <>
      {Object.entries(hidden).map(([name, value]) => (
        <input key={name} type="hidden" name={name} value={value} />
      ))}
      <input type="hidden" name="expectedAmount" value={amountToPay.amount} />
      <input type="hidden" name="expectedCurrency" value={amountToPay.currency} />
      <input type="hidden" name="phoneMethods" value={phoneMethods.join(",")} />
      <input type="hidden" name="idempotencyKey" value={state.idempotencyKey ?? initialKey} />
    </>
  );

  const notice =
    state.error === null || state.error === "earlierAwaiting" || (state.error === "invalid" && hasFieldErrors(state)) ? null : state.error === "sessionEnded" ? (
      <FocusTarget focusKey={state.attempt}>
        <Notice tone="warning" title={account("session.expiredTitle")} role="alert">
          <p>{account("session.expired")}</p>
          {signInAgainOnSessionEnd && (
            <>
              <input type="hidden" name="returnTo" value={returnTo} />
              <button type="submit" formAction={signInAgain} className={buttonClass("secondary")}>
                {account("session.signInAgain")}
              </button>
            </>
          )}
        </Notice>
      </FocusTarget>
    ) : (
      <FocusTarget focusKey={state.attempt}>
        <Notice tone={state.locked ? "warning" : "danger"} role="alert">
          <p>{errorMessage(locale, state.error, state)}</p>
          {state.reference !== null && <p className="text-body-s">{t("errors.reference", { reference: state.reference })}</p>}
        </Notice>
      </FocusTarget>
    );

  if (state.locked) {
    // The same request again, unchanged: the method and number as sent, and the same key.
    const method = names[state.inputs.method] ?? state.inputs.method;
    return (
      <form action={formAction} className={styles.form}>
        {common}
        <input type="hidden" name="method" value={state.inputs.method} />
        <input type="hidden" name="phone" value={state.inputs.phone} />
        {state.acknowledged && <input type="hidden" name="acknowledge" value="true" />}
        {state.uncertain && <input type="hidden" name="uncertain" value="1" />}
        {state.error === "earlierAwaiting" ? (
          <FocusTarget focusKey={state.attempt}>
            <Notice tone="warning" title={t("earlier.title")} role="alert">
              <p>{state.earlierAttempts.length > 0 ? t("earlier.bodyNamed", { requests: earlierText(locale, state.earlierAttempts, names) }) : t("earlier.body")}</p>
              <p>{t("earlier.twice")}</p>
            </Notice>
          </FocusTarget>
        ) : (
          notice
        )}
        <div className={`${ui.card} ${styles.locked}`}>
          <p className="text-label-l">{t("locked.title")}</p>
          <p className="text-body-m">{state.inputs.phone !== "" && phoneMethods.includes(state.inputs.method) ? t("locked.withPhone", { amount, method, phone: state.inputs.phone }) : t("locked.summary", { amount, method })}</p>
        </div>
        <div className={styles.stateActions}>
          <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
            {pending ? t("pay.sending") : state.error === "earlierAwaiting" ? t("earlier.sendAnyway") : t("locked.retry")}
          </button>
          <a href={restartHref} className={buttonClass("tertiary")}>
            {state.error === "earlierAwaiting" ? t("earlier.goBack") : t("locked.startAgain")}
          </a>
        </div>
      </form>
    );
  }

  return (
    <form action={formAction} className={styles.form}>
      {common}
      {notice}
      <div ref={fieldsRef} className={styles.form} key={state.attempt}>
        <fieldset className={styles.methods} aria-describedby={fields.method !== null ? "pay-method-error" : undefined} data-invalid={fields.method !== null ? "true" : undefined}>
          <legend className="text-title-s">{t("pay.chooseMethod")}</legend>
          {groups.map((group) => (
            <div key={group.group} className={styles.group}>
              <p className={`text-label-m ${ui.hint}`} id={`pay-group-${group.group}`}>
                {t(`group.${group.group}`)}
              </p>
              <ul className={styles.methodList} aria-labelledby={`pay-group-${group.group}`}>
                {group.methods.map((method) => (
                  <li key={method.code}>
                    <label className={styles.method}>
                      <input
                        type="radio"
                        name="method"
                        value={method.code}
                        defaultChecked={selected === method.code}
                        className={styles.methodInput}
                        data-needs-phone={method.requiresPhoneNumber ? "true" : "false"}
                        required
                      />
                      <span className={`text-label-m ${styles.logo}`} aria-hidden="true">
                        {method.initials}
                      </span>
                      <span className={styles.methodText}>
                        <span className="text-label-l">{method.name}</span>
                        <span className={`text-body-s ${ui.hint}`}>{method.approveOnPhone ? t("pay.approveOnPhoneHint") : t("pay.redirectHint")}</span>
                      </span>
                    </label>
                  </li>
                ))}
              </ul>
            </div>
          ))}
          {fields.method !== null && <FieldError id="pay-method-error">{fields.method}</FieldError>}
        </fieldset>

        {phoneMethods.length > 0 && (
          <div className={`${ui.field} ${styles.phoneField}`}>
            <label htmlFor="pay-phone" className={`text-label-l ${ui.label}`}>
              {t("pay.phone")}
            </label>
            <p id="pay-phone-hint" className={`text-body-s ${ui.hint}`}>
              {t("pay.phoneHint")}
            </p>
            <input
              id="pay-phone"
              name="phone"
              type="tel"
              inputMode="tel"
              autoComplete="tel"
              maxLength={PHONE_INPUT_MAX_LENGTH}
              defaultValue={phone}
              className={`text-body-l ${ui.input}`}
              aria-invalid={fields.phone !== null}
              aria-describedby={fields.phone !== null ? "pay-phone-hint pay-phone-error" : "pay-phone-hint"}
            />
            {fields.phone !== null && <FieldError id="pay-phone-error">{fields.phone}</FieldError>}
          </div>
        )}
      </div>

      <div className={styles.summary}>
        <button type="submit" className={buttonClass("primary", { fullWidth: true })} disabled={pending} aria-disabled={pending}>
          <Icon name="lock" size={20} />
          {pending ? t("pay.sending") : t("pay.submit", { amount })}
        </button>
        <p className={`text-body-s ${styles.secure}`}>{t("pay.secure")}</p>
      </div>
    </form>
  );
}
