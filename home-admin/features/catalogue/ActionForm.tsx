"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useActionState, useState, type ReactNode } from "react";

import styles from "./catalogue.module.css";
import { IDLE, planAttempt, retryOwed, type ActionOutcome, type Attempt } from "./outcome";
import { ProblemBanner } from "./ui";

export type ServerAction = (previous: ActionOutcome, formData: FormData) => Promise<ActionOutcome>;

/**
 * A new Idempotency-Key. `crypto.randomUUID` exists only in a secure context (HTTPS, or a page
 * served from localhost): the console is served over HTTPS in every deployed environment, and on
 * localhost in development, so it is always there.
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
 * Runs one of the screen's server actions as user actions: each submission is an attempt with its
 * own Idempotency-Key, chosen when the user submits (so the server-rendered form has none and
 * hydration never differs). While the last attempt is owed a retry (outcome.ts `retryOwed`), the
 * form is `frozen`: its fields are disabled and a submission repeats that attempt exactly, with
 * the same key and the values it was sent with.
 */
export function useAttempt(action: ServerAction) {
  const [outcome, dispatch, pending] = useActionState(action, IDLE);
  const [attempt, setAttempt] = useState<Attempt | null>(null);
  const frozen = retryOwed(attempt, outcome);
  const send = (fields: Attempt["fields"]) => {
    const next = planAttempt(attempt, outcome, fields, newKey);
    setAttempt(next);
    dispatch(formDataOf(next));
  };
  return { outcome, pending, frozen, send };
}

/** Shown while a retry is owed: the values are kept as sent, and one button sends them again. */
export function RetryNotice({ locale, pending }: { locale: Locale; pending: boolean }) {
  const t = createTranslator(locale, "adminCatalogue");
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
 * The inside of an ActionForm: the hidden fields, the fields (disabled while the action runs or
 * while a retry is owed, so a retry can only repeat the attempt), the problem and the retry notice.
 */
export function ActionFormFields({
  locale,
  hidden,
  pending,
  frozen,
  outcome,
  children,
  problemExtra,
}: {
  locale: Locale;
  hidden: { readonly [name: string]: string | number };
  pending: boolean;
  frozen: boolean;
  outcome: ActionOutcome;
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
  problemExtra?: (outcome: ActionOutcome) => ReactNode;
}) {
  return (
    <>
      {Object.entries(hidden).map(([name, value]) => (
        <input key={name} type="hidden" name={name} value={String(value)} />
      ))}
      <fieldset disabled={pending || frozen} className={styles.contents}>
        {children({ pending: pending || frozen, outcome })}
      </fieldset>
      <ProblemBanner locale={locale} outcome={outcome} testRun={problemExtra?.(outcome)} />
      {frozen ? <RetryNotice locale={locale} pending={pending} /> : null}
    </>
  );
}

/**
 * A form that runs one of the screen's server actions: it adds the action's Idempotency-Key and
 * the version's identity, lockVersion and market as hidden fields, disables itself while the
 * action runs or while a retry is owed, and shows the API's refusal as a translated message with
 * the correlation ID.
 */
export function ActionForm({
  locale,
  action,
  hidden,
  children,
  problemExtra,
  className,
}: {
  locale: Locale;
  action: ServerAction;
  /** serviceCode, versionId, lockVersion, market and the like. */
  hidden: { readonly [name: string]: string | number };
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
  problemExtra?: (outcome: ActionOutcome) => ReactNode;
  className?: string;
}) {
  const { outcome, pending, frozen, send } = useAttempt(action);
  return (
    <form className={className ?? styles.subRows} action={(formData) => send(fieldsOf(formData))}>
      <ActionFormFields locale={locale} hidden={hidden} pending={pending} frozen={frozen} outcome={outcome} problemExtra={problemExtra}>
        {children}
      </ActionFormFields>
    </form>
  );
}
