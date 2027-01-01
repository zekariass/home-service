"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { startTransition, useActionState, useEffect, useId, useRef, useState, type ReactNode } from "react";

import type { InputError } from "./api";
import styles from "./market-setup.module.css";
import { IDLE, planAttempt, retryOwed, type ActionOutcome, type Attempt } from "./outcome";
import { fieldErrorText, ProblemBanner } from "./ui";

export type ServerAction = (previous: ActionOutcome, formData: FormData) => Promise<ActionOutcome>;

/**
 * A new Idempotency-Key. `crypto.randomUUID` exists only in a secure context (HTTPS, or a page
 * served from localhost), which the console always is.
 */
function newKey(): string {
  return crypto.randomUUID();
}

/** The string values of a submitted form, without the key the attempt itself adds. */
export function fieldsOf(formData: FormData): Attempt["fields"] {
  return [...formData.entries()].flatMap(([name, value]) => (typeof value === "string" && name !== "idempotencyKey" ? [[name, value] as const] : []));
}

function formDataOf(attempt: Attempt): FormData {
  const data = new FormData();
  for (const [name, value] of attempt.fields) data.append(name, value);
  data.set("idempotencyKey", attempt.key);
  return data;
}

/**
 * Runs one of the screens' server actions as user actions: each submission is an attempt with its
 * own Idempotency-Key, chosen when the user submits. While the last attempt is owed a retry
 * (outcome.ts `retryOwed`), the form is `frozen`: a submission repeats that attempt exactly.
 */
export function useAttempt(action: ServerAction) {
  const [outcome, dispatch, pending] = useActionState(action, IDLE);
  const [attempt, setAttempt] = useState<Attempt | null>(null);
  const frozen = retryOwed(attempt, outcome);
  const send = (fields: Attempt["fields"]) => {
    const next = planAttempt(attempt, outcome, fields, newKey);
    setAttempt(next);
    startTransition(() => dispatch(formDataOf(next)));
  };
  return { outcome, pending, frozen, send };
}

/** Shown while a retry is owed: the values are kept as sent, and one button sends them again. */
export function RetryNotice({ locale, pending }: { locale: Locale; pending: boolean }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <div className={styles.subRows}>
      <p className={`text-body-s ${styles.secondary}`}>{t("retry.frozen")}</p>
      <div>
        <button type="submit" className={`text-label-l ${styles.buttonSecondary}`} disabled={pending}>
          {t("retry.button")}
        </button>
      </div>
    </div>
  );
}

/**
 * A form that runs one of the screens' server actions: it adds the action's Idempotency-Key and the
 * record's identity, lockVersion and market as hidden fields, disables itself while the action runs
 * or while a retry is owed, and shows the API's refusal as a translated message with the
 * correlation ID.
 *
 * It submits through `onSubmit`, not `<form action>`: React resets a form's uncontrolled fields
 * after its action, refused or not, which would throw away the operator's edits after a 422 and
 * show other values than the "kept as sent" of a retry. So the fields keep what was sent, and are
 * reset (to the values the page now has) only after the action is done.
 */
export function ActionForm({
  locale,
  action,
  hidden,
  children,
  className,
  onSubmit,
}: {
  locale: Locale;
  action: ServerAction;
  hidden: { readonly [name: string]: string | number };
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
  className?: string;
  /** A check before sending; returning false keeps the form as it is. */
  onSubmit?: (formData: FormData) => boolean;
}) {
  const { outcome, pending, frozen, send } = useAttempt(action);
  const form = useRef<HTMLFormElement>(null);
  useEffect(() => {
    if (outcome.status === "done") form.current?.reset();
  }, [outcome]);
  return (
    <form
      ref={form}
      className={className ?? styles.subRows}
      onSubmit={(event) => {
        event.preventDefault();
        const formData = new FormData(event.currentTarget);
        if (!frozen && onSubmit !== undefined && !onSubmit(formData)) return;
        send(fieldsOf(formData));
      }}
    >
      {Object.entries(hidden).map(([name, value]) => (
        <input key={name} type="hidden" name={name} value={String(value)} />
      ))}
      <fieldset disabled={pending || frozen} className={styles.contents}>
        {children({ pending: pending || frozen, outcome })}
      </fieldset>
      <ProblemBanner locale={locale} outcome={outcome} />
      {frozen ? <RetryNotice locale={locale} pending={pending} /> : null}
    </form>
  );
}

export const errorsOf = (outcome: ActionOutcome): readonly InputError[] => (outcome.status === "failed" ? outcome.errors : []);

/** The field's own problems: those whose pointer is the field's or inside it. */
function errorsAt(errors: readonly InputError[], pointer: string): readonly InputError[] {
  return errors.filter((error) => error.pointer === pointer || error.pointer.startsWith(`${pointer}/`));
}

function Note({ locale, id, errors, hint }: { locale: Locale; id: string; errors: readonly InputError[]; hint?: string }) {
  if (errors.length === 0 && hint === undefined) return null;
  return (
    <span id={id} className={`text-body-s ${errors.length > 0 ? styles.fieldError : styles.secondary}`}>
      {errors.length > 0 ? errors.map((error) => fieldErrorText(locale, error)).join(" ") : hint}
    </span>
  );
}

/** A labelled text input; its problems come from the outcome's errors at `pointer` (default `/<name>`). */
export function TextField({
  locale,
  name,
  label,
  errors,
  hint,
  pointer,
  required,
  defaultValue,
  maxLength = 500,
  placeholder,
  list,
}: {
  locale: Locale;
  name: string;
  label: string;
  errors: readonly InputError[];
  hint?: string;
  pointer?: string;
  required?: boolean;
  defaultValue?: string;
  maxLength?: number;
  placeholder?: string;
  list?: string;
}) {
  const id = useId();
  const mine = errorsAt(errors, pointer ?? `/${name}`);
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      <input
        id={id}
        name={name}
        required={required}
        defaultValue={defaultValue}
        maxLength={maxLength}
        placeholder={placeholder}
        list={list}
        aria-invalid={mine.length > 0}
        aria-describedby={`${id}-note`}
        className={`text-body-m ${styles.input}`}
      />
      <Note locale={locale} id={`${id}-note`} errors={mine} hint={hint} />
    </div>
  );
}

export function TextArea({
  locale,
  name,
  label,
  errors,
  hint,
  required,
  maxLength = 500,
}: {
  locale: Locale;
  name: string;
  label: string;
  errors: readonly InputError[];
  hint?: string;
  required?: boolean;
  maxLength?: number;
}) {
  const id = useId();
  const mine = errorsAt(errors, `/${name}`);
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      <textarea id={id} name={name} maxLength={maxLength} required={required} aria-invalid={mine.length > 0} aria-describedby={`${id}-note`} className={`text-body-m ${styles.textarea}`} />
      <Note locale={locale} id={`${id}-note`} errors={mine} hint={hint} />
    </div>
  );
}

/** The time a version takes effect, typed in the market's own time zone (left empty: now). */
export function EffectiveTime({ locale, timeZone, errors, label, hint }: { locale: Locale; timeZone: string; errors: readonly InputError[]; label: string; hint: string }) {
  const id = useId();
  const t = createTranslator(locale, "adminMarketSetup");
  const mine = errorsAt(errors, "/effectiveFrom");
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      <input id={id} type="datetime-local" name="effectiveFrom" aria-invalid={mine.length > 0} aria-describedby={`${id}-note`} className={`text-body-m ${styles.input}`} />
      <Note locale={locale} id={`${id}-note`} errors={mine} hint={`${hint} ${t("time.zoneHint", { zone: timeZone })}`} />
    </div>
  );
}

/** A checkbox with its label. */
export function Checkbox({ name, label, defaultChecked, value }: { name: string; label: string; defaultChecked?: boolean; value?: string }) {
  return (
    <label className={`text-body-m ${styles.checkbox}`}>
      <input type="checkbox" name={name} value={value} defaultChecked={defaultChecked} />
      {label}
    </label>
  );
}

/**
 * A name in each of the market's languages (`names.<language>`), each with "needs a native
 * speaker's review" (`review.<language>`). A language left empty is a missing translation, which
 * the Market Pack shows (markets.yaml AdminMarketTexts).
 */
export function NameFields({
  locale,
  languages,
  values,
  errors,
}: {
  locale: Locale;
  languages: readonly string[];
  values?: readonly { language: string; text: string; needsReview: boolean }[];
  errors: readonly InputError[];
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <fieldset className={styles.subRows}>
      <legend className="text-label-m">{t("names.legend")}</legend>
      <input type="hidden" name="marketLanguages" value={languages.join(",")} />
      {languages.map((language, index) => {
        const value = values?.find((entry) => entry.language === language);
        return (
          <div key={language} className={styles.subRow}>
            <TextField
              locale={locale}
              name={`names.${language}`}
              pointer={`/names/${index}`}
              label={t("names.inLanguage", { language })}
              errors={errors}
              defaultValue={value?.text}
              maxLength={200}
            />
            <Checkbox name={`review.${language}`} label={t("names.needsReview")} defaultChecked={value?.needsReview ?? false} />
          </div>
        );
      })}
    </fieldset>
  );
}
