"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";
import { useActionState, useEffect, useState, useSyncExternalStore } from "react";

import { FieldError, Notice, buttonClass, ui } from "@/components/ui/ui";

import { resendCode, verifyCode } from "./actions";
import { IDLE } from "./outcome";
import { SignInErrorNotice } from "./SignInErrorNotice";
import styles from "./SignIn.module.css";

/** Seconds until a new code can be asked for, counted down in the browser from the server's value. */
function useCountdown(initialSeconds: number): number {
  const [seconds, setSeconds] = useState(initialSeconds);
  useEffect(() => {
    if (seconds <= 0) return;
    const timer = setTimeout(() => setSeconds((value) => Math.max(0, value - 1)), 1000);
    return () => clearTimeout(timer);
  }, [seconds]);
  return seconds;
}

const subscribeToNothing = () => () => {};

/**
 * Whether this render runs in a hydrated page: false in the server's HTML (and so for a visitor
 * without JavaScript), true once React has hydrated it.
 */
function useHydrated(): boolean {
  return useSyncExternalStore(
    subscribeToNothing,
    () => true,
    () => false,
  );
}

/** Figma "01 Sign-in / OTP" (23:150) and "/ Wrong code" (23:209), in the website's layout. */
export function CodeForm({
  locale,
  codeLength,
  resendInSeconds,
  resent,
}: {
  locale: Locale;
  codeLength: number;
  resendInSeconds: number;
  resent: boolean;
}) {
  const t = createTranslator(locale, "websiteSignIn");
  const [state, verify, verifying] = useActionState(verifyCode, IDLE);
  const [resendState, resend, resending] = useActionState(resendCode, IDLE);
  const seconds = useCountdown(resendInSeconds);
  // The countdown only runs with JavaScript, so only then does the resend button wait for it.
  // Without JavaScript it is always enabled: the hint says how long to wait, and a press before then
  // gets identity's 429, shown as the usual "too many codes" message.
  const waiting = useHydrated() && seconds > 0;
  const fieldError = state.error === "codeFormat" || state.error === "codeWrong" ? state.error : null;
  return (
    <div className={styles.form}>
      {resent && state.error === null && resendState.error === null && (
        <Notice tone="success" role="status">
          {t("code.resent")}
        </Notice>
      )}
      {state.error !== null && fieldError === null && <SignInErrorNotice locale={locale} state={state} />}
      {resendState.error !== null && <SignInErrorNotice locale={locale} state={resendState} />}
      <form action={verify} className={styles.form} noValidate>
        <input type="hidden" name="locale" value={locale} />
        <div className={ui.field}>
          <label htmlFor="code" className={`text-label-l ${ui.label}`}>
            {t("code.label")}
          </label>
          <input
            id="code"
            name="code"
            type="text"
            inputMode="numeric"
            autoComplete="one-time-code"
            pattern="[0-9]*"
            required
            maxLength={codeLength + 4}
            className={`text-title-m ${ui.input} ${styles.codeInput}`}
            aria-invalid={fieldError !== null}
            aria-describedby={fieldError !== null ? "code-error" : undefined}
          />
          {fieldError !== null && (
            <FieldError id="code-error">{fieldError === "codeFormat" ? t("errors.codeFormat", { length: codeLength }) : t("errors.codeWrong")}</FieldError>
          )}
        </div>
        <button type="submit" className={buttonClass("primary", { fullWidth: true })} disabled={verifying} aria-disabled={verifying}>
          {t("code.submit")}
        </button>
      </form>
      <form action={resend} className={styles.resend}>
        <input type="hidden" name="locale" value={locale} />
        {seconds > 0 ? (
          <p className={`text-body-s ${ui.hint}`}>{t("code.resendIn", { seconds })}</p>
        ) : null}
        <button type="submit" className={buttonClass("tertiary")} disabled={waiting || resending} aria-disabled={waiting || resending}>
          {t("code.resend")}
        </button>
      </form>
      <Link href={`/${locale}/sign-in`} className={`text-label-l ${styles.secondaryLink}`}>
        {t("code.changeNumber")}
      </Link>
    </div>
  );
}
