"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { createContext, startTransition, useActionState, useCallback, useContext, useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";

import { Banner } from "@/features/catalogue/ui";
import requestStyles from "@/features/requests/requests.module.css";

import { IDLE, planAttempt, retryOwed, type ActionOutcome, type Attempt } from "./outcome";
import { ProblemBanner } from "./ui";

export type ServerAction = (previous: ActionOutcome, formData: FormData) => Promise<ActionOutcome>;

const NoticeContext = createContext<(outcome: ActionOutcome) => void>(() => {});

/**
 * The notice of a group of forms (the contact panel, the task list): every form reports its
 * outcome here, and the notice then takes the keyboard focus (WCAG 2.2: 2.4.3, 3.3.1, 4.1.3). It
 * outlives the form that started the action: a completed task leaves the list when the page is
 * rendered again, with its form.
 */
export function ActionNoticeProvider({ locale, children }: { locale: Locale; children: ReactNode }) {
  const [notice, setNotice] = useState<{ readonly outcome: ActionOutcome; readonly sequence: number } | null>(null);
  const region = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (notice !== null) region.current?.focus();
  }, [notice]);
  const notify = useCallback((next: ActionOutcome) => setNotice((current) => ({ outcome: next, sequence: (current?.sequence ?? 0) + 1 })), []);
  const t = createTranslator(locale, "adminContacts");
  const outcome = notice?.outcome ?? IDLE;
  return (
    <NoticeContext.Provider value={notify}>
      <div ref={region} tabIndex={-1} role={outcome.status === "failed" ? "alert" : "status"} className={requestStyles.notice} aria-label={t("notice.label")}>
        {outcome.status === "done" ? (
          <Banner tone="info" title={t("notice.done", { action: outcome.action })}>
            {outcome.followUpTaskCreated === true ? t("notice.followUp") : undefined}
          </Banner>
        ) : null}
        {outcome.status === "failed" ? <ProblemBanner locale={locale} outcome={outcome} /> : null}
      </div>
      {children}
    </NoticeContext.Provider>
  );
}

/** A new Idempotency-Key (fulfilment.yaml IdempotencyKey: 16 to 64 letters, digits or hyphens). */
function newKey(): string {
  return crypto.randomUUID();
}

/** The string values of a submitted form, without the fields an attempt itself adds. */
function fieldsOf(formData: FormData): Attempt["fields"] {
  return [...formData.entries()].flatMap(([name, value]) => (typeof value === "string" && name !== "idempotencyKey" && name !== "attemptedAt" ? [[name, value] as const] : []));
}

function formDataOf(attempt: Attempt): FormData {
  const data = new FormData();
  for (const [name, value] of attempt.fields) data.append(name, value);
  data.set("idempotencyKey", attempt.key);
  return data;
}

/**
 * A form that runs one of the screens' server actions, with the hidden fields (the record or task,
 * its lockVersion and the market the page was rendered for) and its fields, disabled while it runs.
 *
 * `idempotent`: each submission is an attempt (outcome.ts `planAttempt`) with its own
 * Idempotency-Key and `attemptedAt` (the browser's clock, from which "tomorrow" is counted), made
 * in the browser at submit time, never rendered. While the last attempt is owed a retry
 * (`retryOwed`: the API may not have run it) the fields are frozen and "Try again" repeats that
 * attempt exactly, so a contact is never logged twice and a retry after midnight keeps its due
 * time. Any final answer ends the attempt: the next submission is a new one with a new key.
 *
 * The typed values stay in the form after a refusal; after a success the form is cleared (`onDone`).
 */
export function ActionForm({
  locale,
  action,
  hidden,
  idempotent = false,
  onDone,
  className,
  children,
}: {
  locale: Locale;
  action: ServerAction;
  hidden: { readonly [name: string]: string | number };
  idempotent?: boolean;
  onDone?: () => void;
  className?: string;
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
}) {
  const notify = useContext(NoticeContext);
  const form = useRef<HTMLFormElement>(null);
  const [attempt, setAttempt] = useState<Attempt | null>(null);
  const [outcome, dispatch, pending] = useActionState(async (previous: ActionOutcome, formData: FormData) => {
    const result = await action(previous, formData);
    if (result.status === "done") {
      form.current?.reset();
      onDone?.();
    }
    if (result.status !== "idle") notify(result);
    return result;
  }, IDLE);
  const frozen = idempotent && retryOwed(attempt, outcome);
  // Submitted by hand, not through `<form action>`, which would clear the fields after every
  // attempt, a refused one included.
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    if (!idempotent) {
      startTransition(() => dispatch(data));
      return;
    }
    const next = planAttempt(attempt, outcome, () => [...fieldsOf(data), ["attemptedAt", String(Date.now())]], newKey);
    setAttempt(next);
    startTransition(() => dispatch(formDataOf(next)));
  }
  const t = createTranslator(locale, "adminContacts");
  return (
    <form ref={form} className={className ?? requestStyles.form} onSubmit={submit}>
      {Object.entries(hidden).map(([name, value]) => (
        <input key={name} type="hidden" name={name} value={String(value)} />
      ))}
      <fieldset disabled={pending || frozen} className={requestStyles.contents}>
        {children({ pending: pending || frozen, outcome })}
      </fieldset>
      {frozen ? (
        <div className={requestStyles.form}>
          <p className={`text-body-s ${requestStyles.secondary}`}>{t("retry.frozen")}</p>
          <div>
            <button type="submit" className={`text-label-l ${requestStyles.button}`} disabled={pending}>
              {t("retry.button")}
            </button>
          </div>
        </div>
      ) : null}
    </form>
  );
}
