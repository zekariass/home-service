"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { createContext, startTransition, useActionState, useCallback, useContext, useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";

import { Banner } from "@/features/catalogue/ui";
import requestStyles from "@/features/requests/requests.module.css";

import { IDLE, type ActionOutcome } from "./outcome";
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

/**
 * A form that runs one of the screens' server actions, with the hidden fields (the record or task,
 * its lockVersion and the market the page was rendered for) and its fields, disabled while it runs.
 *
 * `idempotent`: the form sends an `idempotencyKey`. The key is made at the first submit and kept
 * for every retry until an attempt succeeds, so a retry after a lost answer or an error is the same
 * request to the API (communications.yaml RETRIES) and never logs a contact twice; the next submit
 * after a success gets a new key. The key is made in the browser at submit time, never rendered.
 *
 * The typed values stay in the form after a refusal, so a retry sends the same thing; after a
 * success the form is cleared (`onDone`).
 */
export function ActionForm({
  action,
  hidden,
  idempotent = false,
  onDone,
  className,
  children,
}: {
  action: ServerAction;
  hidden: { readonly [name: string]: string | number };
  idempotent?: boolean;
  onDone?: () => void;
  className?: string;
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
}) {
  const notify = useContext(NoticeContext);
  const key = useRef<string | null>(null);
  const form = useRef<HTMLFormElement>(null);
  const [outcome, dispatch, pending] = useActionState(async (previous: ActionOutcome, formData: FormData) => {
    if (idempotent) {
      key.current ??= newKey();
      formData.set("idempotencyKey", key.current);
    }
    const result = await action(previous, formData);
    if (result.status === "done") {
      key.current = null;
      form.current?.reset();
      onDone?.();
    }
    if (result.status !== "idle") notify(result);
    return result;
  }, IDLE);
  // Submitted by hand, not through `<form action>`, which would clear the fields after every
  // attempt, a refused one included.
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    startTransition(() => dispatch(data));
  }
  return (
    <form ref={form} className={className ?? requestStyles.form} onSubmit={submit}>
      {Object.entries(hidden).map(([name, value]) => (
        <input key={name} type="hidden" name={name} value={String(value)} />
      ))}
      <fieldset disabled={pending} className={requestStyles.contents}>
        {children({ pending, outcome })}
      </fieldset>
    </form>
  );
}
