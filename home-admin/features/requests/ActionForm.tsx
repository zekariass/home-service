"use client";

import { createTranslator, type Locale } from "@home-service/i18n";
import { createContext, useActionState, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from "react";

import { Banner } from "@/features/catalogue/ui";

import { IDLE, type ActionOutcome } from "./outcome";
import styles from "./requests.module.css";
import { ProblemBanner } from "./ui";

export type ServerAction = (previous: ActionOutcome, formData: FormData) => Promise<ActionOutcome>;

const NoticeContext = createContext<(outcome: ActionOutcome) => void>(() => {});

/**
 * The page's notice after an action (WCAG 2.2: 2.4.3 focus order, 3.3.1 error identification,
 * 4.1.3 status messages). Every action of the page reports its outcome here, and the notice at the
 * top of the page then takes the keyboard focus: the confirmation ("Offer sent") or the refusal
 * with its reason, field problems and the API's correlation ID. The notice sits above the page's
 * content, so it outlives the form that started the action: after a change the page is rendered
 * again with the new state, and a form whose action no longer applies is gone.
 */
export function ActionNoticeProvider({ locale, children }: { locale: Locale; children: ReactNode }) {
  const [notice, setNotice] = useState<{ readonly outcome: ActionOutcome; readonly sequence: number } | null>(null);
  const region = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (notice !== null) region.current?.focus();
  }, [notice]);
  const notify = useCallback((next: ActionOutcome) => setNotice((current) => ({ outcome: next, sequence: (current?.sequence ?? 0) + 1 })), []);
  const t = createTranslator(locale, "adminRequests");
  const outcome = notice?.outcome ?? IDLE;
  return (
    <NoticeContext.Provider value={notify}>
      <div ref={region} tabIndex={-1} role={outcome.status === "failed" ? "alert" : "status"} className={styles.notice} aria-label={t("notice.label")}>
        {outcome.status === "done" ? <Banner tone="info" title={t("notice.done", { action: outcome.action })} /> : null}
        {outcome.status === "failed" ? <ProblemBanner locale={locale} outcome={outcome} /> : null}
      </div>
      {children}
    </NoticeContext.Provider>
  );
}

/**
 * The inside of an ActionForm: the hidden fields (the record's identity, its lockVersion and the
 * market the page was rendered for) and the fields, disabled while the action runs.
 */
export function ActionFormFields({
  hidden,
  pending,
  outcome,
  children,
}: {
  hidden: { readonly [name: string]: string | number };
  pending: boolean;
  outcome: ActionOutcome;
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
}) {
  return (
    <>
      {Object.entries(hidden).map(([name, value]) => (
        <input key={name} type="hidden" name={name} value={String(value)} />
      ))}
      <fieldset disabled={pending} className={styles.contents}>
        {children({ pending, outcome })}
      </fieldset>
    </>
  );
}

/**
 * A form that runs one of the screens' server actions. Its outcome goes to the page's notice
 * (ActionNoticeProvider), which takes the focus; field problems are also shown at their fields.
 */
export function ActionForm({
  action,
  hidden,
  children,
  className,
}: {
  action: ServerAction;
  hidden: { readonly [name: string]: string | number };
  children: (state: { pending: boolean; outcome: ActionOutcome }) => ReactNode;
  className?: string;
}) {
  const [outcome, dispatch, pending] = useActionState(action, IDLE);
  const notify = useContext(NoticeContext);
  useEffect(() => {
    if (outcome.status !== "idle") notify(outcome);
  }, [outcome, notify]);
  return (
    <form className={className ?? styles.form} action={dispatch}>
      <ActionFormFields hidden={hidden} pending={pending} outcome={outcome}>
        {children}
      </ActionFormFields>
    </form>
  );
}
