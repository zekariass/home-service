"use client";

import { createTranslator, formatEthiopianDate, formatTimeWithEthiopianLocalTime, type Locale } from "@home-service/i18n/website";
import { useActionState } from "react";

import { signInAgain } from "@/app/actions";
import { FieldError, Notice, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";

import { createDataRequest, savePreferences, saveProfile } from "./actions";
import { IDLE_SETTINGS, NAME_MAX_LENGTH, EMAIL_MAX_LENGTH, type SettingsFormState } from "./outcome";

/** The step-up prompt inside a form: the code sent to the account's phone (Figma "01 Sign-in / OTP"). */
function StepUpFields({ locale, state, pending }: { locale: Locale; state: SettingsFormState; pending: boolean }) {
  const t = createTranslator(locale, "websiteSignIn");
  if (state.stepUp === null) return null;
  const error = state.stepUpError === "codeWrong" ? t("errors.codeWrong") : state.stepUpError === "codeFormat" ? t("errors.codeFormat", { length: state.stepUp.codeLength }) : null;
  return (
    <section className={`${ui.card} ${styles.section}`} aria-labelledby="step-up-title">
      <h3 id="step-up-title" className="text-title-s">
        {t("stepUp.title")}
      </h3>
      <Notice tone="info" role="status">
        {t("stepUp.sent")}
      </Notice>
      <input type="hidden" name="stepUpChallengeId" value={state.stepUp.challengeId} />
      <input type="hidden" name="stepUpCodeLength" value={state.stepUp.codeLength} />
      <div className={ui.field}>
        <label htmlFor="step-up-code" className={`text-label-l ${ui.label}`}>
          {t("code.label")}
        </label>
        <input
          id="step-up-code"
          name="stepUpCode"
          type="text"
          inputMode="numeric"
          autoComplete="one-time-code"
          pattern="[0-9]*"
          maxLength={state.stepUp.codeLength + 4}
          className={`text-title-m ${ui.input}`}
          aria-invalid={error !== null}
          aria-describedby={error !== null ? "step-up-error" : undefined}
        />
        {error !== null && <FieldError id="step-up-error">{error}</FieldError>}
      </div>
      <div className={styles.actions}>
        <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
          {t("stepUp.submit")}
        </button>
        {/* A full reload drops the prompt and the values. */}
        <a href={`/${locale}/account/settings`} className={buttonClass("tertiary")}>
          {t("stepUp.cancel")}
        </a>
      </div>
    </section>
  );
}

/** A settings form's error that is not about one field. */
function SettingsNotice({ locale, state }: { locale: Locale; state: SettingsFormState }) {
  const t = createTranslator(locale, "websiteAccount");
  const signIn = createTranslator(locale, "websiteSignIn");
  const shell = createTranslator(locale, "websiteShell");
  if (state.error === null) return null;
  if (state.error === "sessionEnded") {
    return (
      <Notice tone="warning" title={t("session.expiredTitle")} role="alert">
        <p>{t("session.expired")}</p>
        <input type="hidden" name="returnTo" value={`/${locale}/account/settings`} />
        <button type="submit" formAction={signInAgain} className={buttonClass("secondary")}>
          {t("session.signInAgain")}
        </button>
      </Notice>
    );
  }
  if (state.error === "nothingChanged") return <Notice tone="info" role="status">{t("profile.nothingChanged")}</Notice>;
  const message = (() => {
    switch (state.error) {
      case "invalid":
        return t("form.errorSummary");
      case "conflict":
        return t("errors.conflict");
      case "alreadyOpen":
        return t("dataRequests.alreadyOpen");
      case "tooManyRequests":
        return t("dataRequests.tooMany");
      case "tooManyChanges":
        return state.minutes === null ? t("errors.tooManyChangesLater") : t("errors.tooManyChanges", { minutes: state.minutes });
      case "stepUpLocked":
        return state.minutes === null ? signIn("locked.bodyLater") : signIn("locked.body", { minutes: state.minutes });
      default:
        return shell("states.errorBody");
    }
  })();
  return (
    <Notice tone="danger" role="alert">
      <p>{message}</p>
      {state.reference !== null && (state.error === "generic" || state.error === "unavailable") && <p>{shell("states.errorReference", { reference: state.reference })}</p>}
    </Notice>
  );
}

const PROFILE_FIELD_MESSAGES = {
  firstNameRequired: "profile.firstNameRequired",
  emailInvalid: "profile.emailInvalid",
  tooLong: "errors.tooLong",
  invalid: "errors.invalid",
} as const;

export interface ProfileFormValues {
  readonly firstName: string;
  readonly lastName: string;
  readonly email: string;
  readonly phone: string;
  readonly lockVersion: number;
}

/** Profile (Figma "20 Profile", 33:4480): names and email; the phone number is identity's. */
export function ProfileForm({ locale, profile }: { locale: Locale; profile: ProfileFormValues }) {
  const t = createTranslator(locale, "websiteAccount");
  const [state, dispatch, pending] = useActionState(saveProfile, IDLE_SETTINGS);
  const submitted = Object.keys(state.inputs).length > 0;
  const value = (name: "firstName" | "lastName" | "email") => (submitted ? (state.inputs[name] ?? "") : profile[name]);
  const field = (name: "firstName" | "lastName" | "email", label: string, options: { type: string; autoComplete: string; maxLength: number; hint?: string }) => {
    const code = state.fieldErrors[name];
    const describedBy = [options.hint !== undefined ? `${name}-hint` : null, code !== undefined ? `${name}-error` : null].filter(Boolean).join(" ") || undefined;
    return (
      <div className={ui.field}>
        <label htmlFor={name} className={`text-label-l ${ui.label}`}>
          {label}
        </label>
        <input
          id={name}
          name={name}
          type={options.type}
          autoComplete={options.autoComplete}
          maxLength={options.maxLength}
          defaultValue={value(name)}
          readOnly={state.stepUp !== null}
          className={`text-body-l ${ui.input}`}
          aria-invalid={code !== undefined}
          aria-describedby={describedBy}
        />
        {options.hint !== undefined && (
          <p id={`${name}-hint`} className={`text-body-s ${ui.hint}`}>
            {options.hint}
          </p>
        )}
        {code !== undefined && <FieldError id={`${name}-error`}>{t(PROFILE_FIELD_MESSAGES[code])}</FieldError>}
      </div>
    );
  };
  return (
    <form action={dispatch} className={styles.form} noValidate aria-labelledby="profile-title">
      <h2 id="profile-title" className="text-title-m">
        {t("profile.title")}
      </h2>
      <input type="hidden" name="locale" value={locale} />
      <input type="hidden" name="lockVersion" value={profile.lockVersion} />
      <SettingsNotice locale={locale} state={state} />
      {field("firstName", t("profile.firstName"), { type: "text", autoComplete: "given-name", maxLength: NAME_MAX_LENGTH })}
      {field("lastName", t("profile.lastName"), { type: "text", autoComplete: "family-name", maxLength: NAME_MAX_LENGTH })}
      {field("email", t("profile.email"), { type: "email", autoComplete: "email", maxLength: EMAIL_MAX_LENGTH, hint: t("profile.emailHint") })}
      <div className={ui.field}>
        <span className={`text-label-l ${ui.label}`} id="phone-label">
          {t("profile.phone")}
        </span>
        <p className="text-body-l" aria-labelledby="phone-label" aria-describedby="phone-hint">
          {profile.phone}
        </p>
        <p id="phone-hint" className={`text-body-s ${ui.hint}`}>
          {t("profile.phoneHint")}
        </p>
      </div>
      <StepUpFields locale={locale} state={state} pending={pending} />
      {state.stepUp === null && (
        <div>
          <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
            {t("profile.save")}
          </button>
        </div>
      )}
    </form>
  );
}

/** A fixed date and time to show what each display looks like (not today: the page stays cacheable). */
const EXAMPLE_DATE = "2027-01-07";
const EXAMPLE_TIME = "08:00";

export interface PreferencesFormValues {
  readonly language: string;
  readonly calendarDisplay: "GREGORIAN" | "ETHIOPIAN";
  readonly showLocalTime: boolean;
  readonly lockVersion: number;
  /** The market's languages: code and the name to show. */
  readonly languages: readonly { readonly code: string; readonly name: string }[];
}

/**
 * Language, calendar and local time (Figma "20 Profile / Language, market, calendar", 33:4480).
 * OPEN-QUESTION (Follow-ups): the markets API does not say which calendar displays a market offers;
 * customer.yaml says a market without them refuses other values (422). Until it does, both choices
 * are offered and a refusal shows the form error.
 */
export function PreferencesForm({ locale, preferences }: { locale: Locale; preferences: PreferencesFormValues }) {
  const t = createTranslator(locale, "websiteAccount");
  const [state, dispatch, pending] = useActionState(savePreferences, IDLE_SETTINGS);
  const gregorian = new Intl.DateTimeFormat(locale, { dateStyle: "long", timeZone: "UTC" }).format(new Date(`${EXAMPLE_DATE}T00:00:00Z`));
  return (
    <form action={dispatch} className={styles.form} aria-labelledby="preferences-title">
      <h2 id="preferences-title" className="text-title-m">
        {t("preferences.title")}
      </h2>
      <input type="hidden" name="locale" value={locale} />
      <input type="hidden" name="lockVersion" value={preferences.lockVersion} />
      <SettingsNotice locale={locale} state={state} />
      <div className={ui.field}>
        <label htmlFor="language" className={`text-label-l ${ui.label}`}>
          {t("preferences.language")}
        </label>
        <select id="language" name="language" defaultValue={preferences.language} className={`text-body-l ${ui.input}`}>
          {preferences.languages.map((language) => (
            <option key={language.code} value={language.code} lang={language.code}>
              {language.name}
            </option>
          ))}
        </select>
      </div>
      <fieldset className={styles.radioGroup}>
        <legend className={`text-label-l ${ui.label}`}>{t("preferences.calendar")}</legend>
        <label className={ui.checkboxRow}>
          <input type="radio" name="calendarDisplay" value="GREGORIAN" defaultChecked={preferences.calendarDisplay === "GREGORIAN"} className={ui.checkbox} />
          <span className="text-body-m">
            {t("preferences.calendarGregorian")} <span className={styles.secondary}>({t("preferences.example", { example: gregorian })})</span>
          </span>
        </label>
        <label className={ui.checkboxRow}>
          <input type="radio" name="calendarDisplay" value="ETHIOPIAN" defaultChecked={preferences.calendarDisplay === "ETHIOPIAN"} className={ui.checkbox} />
          <span className="text-body-m">
            {t("preferences.calendarEthiopian")}{" "}
            <span className={styles.secondary}>({t("preferences.example", { example: formatEthiopianDate(locale, EXAMPLE_DATE) })})</span>
          </span>
        </label>
      </fieldset>
      <label className={ui.checkboxRow}>
        <input type="checkbox" name="showLocalTime" defaultChecked={preferences.showLocalTime} className={ui.checkbox} />
        <span className="text-body-m">
          {t("preferences.localTime")}{" "}
          <span className={styles.secondary}>({t("preferences.example", { example: formatTimeWithEthiopianLocalTime(locale, EXAMPLE_TIME) })})</span>
        </span>
      </label>
      <div>
        <button type="submit" className={buttonClass("primary")} disabled={pending} aria-disabled={pending}>
          {t("preferences.save")}
        </button>
      </div>
    </form>
  );
}

/** The two buttons that make a data-protection request, with the step-up prompt when needed. */
export function DataRequestForm({ locale, idempotencyKey }: { locale: Locale; idempotencyKey: string }) {
  const t = createTranslator(locale, "websiteAccount");
  const [state, dispatch, pending] = useActionState(createDataRequest, IDLE_SETTINGS);
  return (
    <form action={dispatch} className={styles.form}>
      <input type="hidden" name="locale" value={locale} />
      <input type="hidden" name="idempotencyKey" value={idempotencyKey} />
      <SettingsNotice locale={locale} state={state} />
      {state.stepUp !== null ? (
        <>
          <input type="hidden" name="kind" value={state.inputs.kind ?? ""} />
          <p className="text-label-l">{t("dataRequests.kind", { kind: state.inputs.kind ?? "" })}</p>
          <StepUpFields locale={locale} state={state} pending={pending} />
        </>
      ) : (
        <div className={styles.actions}>
          <button type="submit" name="kind" value="DATA_COPY" className={buttonClass("secondary")} disabled={pending} aria-disabled={pending}>
            {t("dataRequests.askCopy")}
          </button>
          <button type="submit" name="kind" value="ACCOUNT_DELETION" className={buttonClass("danger")} disabled={pending} aria-disabled={pending}>
            {t("dataRequests.askDeletion")}
          </button>
        </div>
      )}
    </form>
  );
}
