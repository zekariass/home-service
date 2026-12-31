"use client";

import { createTranslator, type Locale } from "@home-service/i18n/website";
import { useActionState } from "react";

import { FieldError, Notice, buttonClass, ui } from "@/components/ui/ui";

import { requestCode } from "./actions";
import { IDLE } from "./outcome";
import { SignInErrorNotice } from "./SignInErrorNotice";
import styles from "./SignIn.module.css";

/** Figma "01 Sign-in / Phone number" (23:91), in the website's layout. */
export function PhoneForm({ locale, next, callingCode, expired }: { locale: Locale; next: string; callingCode: string | null; expired: boolean }) {
  const t = createTranslator(locale, "websiteSignIn");
  const [state, dispatch, pending] = useActionState(requestCode, IDLE);
  const fieldError = state.error === "phoneInvalid" || state.error === "phoneRejected" ? state.error : null;
  return (
    <form action={dispatch} className={styles.form} noValidate>
      <input type="hidden" name="locale" value={locale} />
      <input type="hidden" name="next" value={next} />
      {expired && state.error === null && <Notice tone="info" role="status">{t("errors.signInExpired")}</Notice>}
      {state.error !== null && fieldError === null && <SignInErrorNotice locale={locale} state={state} />}
      <div className={ui.field}>
        <label htmlFor="phone" className={`text-label-l ${ui.label}`}>
          {t("phone.label")}
        </label>
        <div className={styles.phoneRow}>
          {callingCode !== null && (
            <span className={`text-body-l ${styles.callingCode}`}>
              <span aria-hidden="true">+{callingCode}</span>
              <span className="visually-hidden">{t("phone.callingCode", { code: `+${callingCode}` })}</span>
            </span>
          )}
          <input
            id="phone"
            name="phone"
            type="tel"
            inputMode="tel"
            autoComplete="tel"
            required
            maxLength={40}
            defaultValue={state.phone}
            className={`text-body-l ${ui.input}`}
            aria-invalid={fieldError !== null}
            aria-describedby={fieldError !== null ? "phone-error phone-hint" : "phone-hint"}
          />
        </div>
        <p id="phone-hint" className={`text-body-s ${ui.hint}`}>
          {t("phone.hint")}
        </p>
        {fieldError !== null && <FieldError id="phone-error">{t(`errors.${fieldError}`)}</FieldError>}
      </div>
      <button type="submit" className={buttonClass("primary", { fullWidth: true })} disabled={pending} aria-disabled={pending}>
        {t("phone.submit")}
      </button>
    </form>
  );
}
