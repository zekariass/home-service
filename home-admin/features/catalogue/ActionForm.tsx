"use client";

import type { Locale } from "@home-service/i18n";
import { useActionState, useRef, type ReactNode } from "react";

import styles from "./catalogue.module.css";
import { IDLE, nextAttemptKey, type ActionOutcome } from "./outcome";
import { ProblemBanner } from "./ui";

export type ServerAction = (previous: ActionOutcome, formData: FormData) => Promise<ActionOutcome>;

function newKey(): string {
  return crypto.randomUUID();
}

/**
 * The key for the next submission of a form: a new one for a new action, the same one while the
 * last attempt may be retried unchanged (outcome.ts `nextAttemptKey`). Kept in a ref and chosen
 * when the user submits, so the server-rendered form has none and hydration never differs.
 */
export function useAttemptKey(outcome: ActionOutcome): () => string {
  const current = useRef<string | null>(null);
  return () => {
    current.current = current.current === null ? newKey() : nextAttemptKey(current.current, outcome, newKey);
    return current.current;
  };
}

/**
 * A form that runs one of the screen's server actions: it adds the action's Idempotency-Key and
 * the version's identity and lockVersion as hidden fields, disables itself while the action runs,
 * and shows the API's refusal as a translated message with the correlation ID.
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
  /** serviceCode, versionId, lockVersion and the like. */
  hidden: { readonly [name: string]: string | number };
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
  problemExtra?: (outcome: ActionOutcome) => ReactNode;
  className?: string;
}) {
  const [outcome, dispatch, pending] = useActionState(action, IDLE);
  const attemptKey = useAttemptKey(outcome);
  return (
    <form
      className={className ?? styles.subRows}
      action={(formData) => {
        formData.set("idempotencyKey", attemptKey());
        dispatch(formData);
      }}
    >
      {Object.entries(hidden).map(([name, value]) => (
        <input key={name} type="hidden" name={name} value={String(value)} />
      ))}
      <fieldset disabled={pending} className={styles.contents}>
        {children({ pending, outcome })}
      </fieldset>
      <ProblemBanner locale={locale} outcome={outcome} testRun={problemExtra?.(outcome)} />
    </form>
  );
}
