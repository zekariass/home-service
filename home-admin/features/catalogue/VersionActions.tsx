"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useRouter } from "next/navigation";
import { useId, useState, useTransition } from "react";

import { ActionForm, fieldsOf, RetryNotice, useAttempt, type ServerAction } from "./ActionForm";
import type { InputError } from "./api";
import styles from "./catalogue.module.css";
import { TestRunView } from "./TestRunView";
import { fieldErrorText, ProblemBanner } from "./ui";

/*
 * The forms of a version's side column: send for approval, withdraw, discard, cancel a scheduled
 * version, the checker's decision, and the form version's publication. Each runs one server
 * action through ActionForm (Idempotency-Key per user action, lockVersion from the page).
 */

type VersionRef = {
  readonly serviceCode: string;
  readonly versionId: string;
  readonly lockVersion: number;
  /** The market the page was rendered for; the server action refuses to act in another one. */
  readonly market: string;
};

function TextArea({ locale, name, label, required, errors, hint }: { locale: Locale; name: string; label: string; required?: boolean; errors: readonly InputError[]; hint?: string }) {
  const id = useId();
  const mine = errors.filter((error) => error.pointer === `/${name}`);
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      <textarea
        id={id}
        name={name}
        maxLength={500}
        required={required}
        aria-invalid={mine.length > 0}
        aria-describedby={`${id}-note`}
        className={`text-body-m ${styles.textarea}`}
      />
      <span id={`${id}-note`} className={`text-body-s ${mine.length > 0 ? styles.fieldError : styles.secondary}`}>
        {mine.length > 0 ? mine.map((error) => fieldErrorText(locale, error)).join(" ") : hint}
      </span>
    </div>
  );
}

function EffectiveTime({ locale, timeZone, errors, label, hint }: { locale: Locale; timeZone: string; errors: readonly InputError[]; label: string; hint: string }) {
  const id = useId();
  const t = createTranslator(locale, "adminCatalogue");
  const mine = errors.filter((error) => error.pointer === "/effectiveFrom");
  return (
    <div className={styles.field}>
      <label htmlFor={id} className="text-label-m">
        {label}
      </label>
      <input id={id} type="datetime-local" name="effectiveFrom" aria-invalid={mine.length > 0} aria-describedby={`${id}-note`} className={`text-body-m ${styles.input}`} />
      <span id={`${id}-note`} className={`text-body-s ${mine.length > 0 ? styles.fieldError : styles.secondary}`}>
        {mine.length > 0 ? mine.map((error) => fieldErrorText(locale, error)).join(" ") : `${hint} ${t("time.zoneHint", { zone: timeZone })}`}
      </span>
    </div>
  );
}

const errorsOf = (outcome: { status: string; errors?: readonly InputError[] }) => (outcome.status === "failed" ? (outcome.errors ?? []) : []);

/** Send a draft for approval (submitAdminPriceBookVersion): effective time and a note for the checker. */
export function SubmitForm({
  locale,
  version,
  timeZone,
  action,
  blocked,
}: {
  locale: Locale;
  version: VersionRef;
  timeZone: string;
  action: ServerAction;
  /** Why the button is disabled (the version's own test cases fail), or null. */
  blocked: string | null;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <ActionForm
      locale={locale}
      action={action}
      hidden={version}
      problemExtra={(outcome) => (outcome.status === "failed" && outcome.testRun !== null ? <TestRunView locale={locale} run={outcome.testRun} /> : null)}
    >
      {({ pending, outcome }) => (
        <>
          <EffectiveTime locale={locale} timeZone={timeZone} errors={errorsOf(outcome)} label={t("submit.effectiveFrom")} hint={t("submit.effectiveFromHint")} />
          <TextArea locale={locale} name="note" label={t("submit.note")} errors={errorsOf(outcome)} hint={t("submit.noteHint")} />
          <button type="submit" className={`text-label-l ${styles.button} ${styles.wide}`} disabled={pending || blocked !== null}>
            {t("submit.button")}
          </button>
        </>
      )}
    </ActionForm>
  );
}

/** A small form with an optional or required reason and one button. */
function ReasonForm({
  locale,
  version,
  action,
  button,
  reasonLabel,
  reasonRequired,
  tone,
}: {
  locale: Locale;
  version: VersionRef;
  action: ServerAction;
  button: string;
  reasonLabel: string;
  reasonRequired: boolean;
  tone: "secondary" | "danger";
}) {
  return (
    <ActionForm locale={locale} action={action} hidden={version}>
      {({ pending, outcome }) => (
        <>
          <TextArea locale={locale} name="reason" label={reasonLabel} required={reasonRequired} errors={errorsOf(outcome)} />
          <button type="submit" className={`text-label-l ${tone === "danger" ? styles.buttonDanger : styles.buttonSecondary} ${styles.wide}`} disabled={pending}>
            {button}
          </button>
        </>
      )}
    </ActionForm>
  );
}

export function WithdrawForm({ locale, version, action }: { locale: Locale; version: VersionRef; action: ServerAction }) {
  const t = createTranslator(locale, "adminCatalogue");
  return <ReasonForm locale={locale} version={version} action={action} button={t("withdraw.button")} reasonLabel={t("withdraw.reason")} reasonRequired={false} tone="secondary" />;
}

export function DiscardForm({ locale, version, action }: { locale: Locale; version: VersionRef; action: ServerAction }) {
  const t = createTranslator(locale, "adminCatalogue");
  return <ReasonForm locale={locale} version={version} action={action} button={t("discard.button")} reasonLabel={t("discard.reason")} reasonRequired={false} tone="danger" />;
}

export function CancelForm({ locale, version, action }: { locale: Locale; version: VersionRef; action: ServerAction }) {
  const t = createTranslator(locale, "adminCatalogue");
  return <ReasonForm locale={locale} version={version} action={action} button={t("cancel.button")} reasonLabel={t("cancel.reason")} reasonRequired tone="danger" />;
}

/**
 * The checker's decision (decideAdminPriceBookVersion): approve the reviewed run, or reject with a
 * reason. `reviewedSubmission` and `reviewedTestRun` are the submission and the run the page showed.
 * `blocked` says why the staff member may not decide (a maker, no permission): the buttons are then
 * disabled, and the API's 403 is still shown if it refuses one the console could not see.
 */
export function DecisionForm({
  locale,
  serviceCode,
  versionId,
  market,
  reviewedSubmission,
  reviewedTestRun,
  action,
  blocked,
}: {
  locale: Locale;
  serviceCode: string;
  versionId: string;
  market: string;
  reviewedSubmission: string;
  reviewedTestRun: string | null;
  action: ServerAction;
  blocked: string | null;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <ActionForm locale={locale} action={action} hidden={{ serviceCode, versionId, market, reviewedSubmission, reviewedTestRun: reviewedTestRun ?? "" }}>
      {({ pending, outcome }) => (
        <>
          <TextArea locale={locale} name="reason" label={t("decision.reason")} errors={errorsOf(outcome)} hint={t("decision.reasonHint")} />
          <div className={styles.buttonRow}>
            <button type="submit" name="decision" value="REJECT" className={`text-label-l ${styles.buttonSecondary}`} disabled={pending || blocked !== null}>
              {t("decision.reject")}
            </button>
            <button type="submit" name="decision" value="APPROVE" className={`text-label-l ${styles.button}`} disabled={pending || blocked !== null || reviewedTestRun === null}>
              {t("decision.approve")}
            </button>
          </div>
          {blocked === null ? null : <p className={`text-body-s ${styles.secondary}`}>{blocked}</p>}
        </>
      )}
    </ActionForm>
  );
}

/** Publish a form version (publishAdminServiceFormVersion), now or from a future time. */
export function PublishFormForm({ locale, version, timeZone, action }: { locale: Locale; version: VersionRef; timeZone: string; action: ServerAction }) {
  const t = createTranslator(locale, "adminCatalogue");
  return (
    <ActionForm locale={locale} action={action} hidden={version}>
      {({ pending, outcome }) => (
        <>
          <EffectiveTime locale={locale} timeZone={timeZone} errors={errorsOf(outcome)} label={t("publishForm.effectiveFrom")} hint={t("publishForm.effectiveFromHint")} />
          <TextArea locale={locale} name="reason" label={t("publishForm.reason")} errors={errorsOf(outcome)} />
          <button type="submit" className={`text-label-l ${styles.button} ${styles.wide}`} disabled={pending}>
            {t("publishForm.button")}
          </button>
        </>
      )}
    </ActionForm>
  );
}

/**
 * The form definition editor: the whole definition as JSON (contracts/forms/form-definition.schema.json),
 * checked for JSON here and for the format by the backend (422 with each problem's pointer). A visual
 * form builder is a follow-up.
 */
export function FormDefinitionEditor({
  locale,
  serviceCode,
  versionId,
  lockVersion,
  market,
  definition,
  changeSummary,
  action,
  readOnly,
}: {
  locale: Locale;
  serviceCode: string;
  versionId: string | null;
  lockVersion: number | null;
  market: string;
  definition: string;
  changeSummary: string;
  action: ServerAction;
  readOnly: boolean;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const { outcome, pending, frozen, send } = useAttempt(action);
  const [text, setText] = useState(definition);
  const [jsonError, setJsonError] = useState(false);
  const id = useId();
  return (
    <form
      className={styles.subRows}
      action={(formData) => {
        if (!frozen) {
          try {
            JSON.parse(text);
          } catch {
            setJsonError(true);
            return;
          }
        }
        setJsonError(false);
        send(fieldsOf(formData));
      }}
    >
      <input type="hidden" name="serviceCode" value={serviceCode} />
      <input type="hidden" name="market" value={market} />
      <input type="hidden" name="versionId" value={versionId ?? ""} />
      <input type="hidden" name="lockVersion" value={lockVersion ?? ""} />
      <fieldset disabled={frozen} className={styles.contents}>
      {readOnly ? null : (
        <div className={styles.field}>
          <label htmlFor={`${id}-summary`} className="text-label-m">
            {t("editor.changeSummary")}
          </label>
          <input id={`${id}-summary`} name="changeSummary" maxLength={500} defaultValue={changeSummary} className={`text-body-m ${styles.input}`} />
        </div>
      )}
      <div className={styles.field}>
        <label htmlFor={id} className="text-label-m">
          {t("formEditor.definition")}
        </label>
        <textarea
          id={id}
          name="definition"
          spellCheck={false}
          readOnly={readOnly}
          aria-invalid={jsonError}
          aria-describedby={`${id}-note`}
          className={`text-body-s ${styles.textarea} ${styles.codeEditor}`}
          value={text}
          onChange={(event) => setText(event.target.value)}
        />
        <span id={`${id}-note`} className={`text-body-s ${jsonError ? styles.fieldError : styles.secondary}`}>
          {jsonError ? fieldErrorText(locale, { pointer: "/definition", code: "invalid_json" }) : t("formEditor.definitionHint")}
        </span>
      </div>
      </fieldset>
      <ProblemBanner locale={locale} outcome={outcome} />
      {frozen ? <RetryNotice locale={locale} pending={pending} /> : readOnly ? null : (
        <div>
          <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
            {versionId === null ? t("editor.create") : t("editor.save")}
          </button>
        </div>
      )}
    </form>
  );
}

/** Runs the test cases again: the page runs them on every render (the run changes nothing). */
export function RunAgainButton({ locale }: { locale: Locale }) {
  const t = createTranslator(locale, "adminCatalogue");
  const router = useRouter();
  const [pending, startTransition] = useTransition();
  return (
    <button type="button" className={`text-label-m ${styles.buttonSecondary} ${styles.small}`} disabled={pending} onClick={() => startTransition(() => router.refresh())}>
      {pending ? t("testRun.running") : t("testRun.runAgain")}
    </button>
  );
}
