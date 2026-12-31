"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useState, type ReactNode } from "react";

import { fieldsOf, RetryNotice, useAttempt, type ServerAction } from "./ActionForm";
import type { InputError, PriceBookContent } from "./api";
import styles from "./catalogue.module.css";
import { canonicalJson } from "./diff";
import type { ActionOutcome } from "./outcome";
import { PriceBookEditor } from "./PriceBookEditor";
import { contentFromModel, modelFromContent, type PriceBookDraft } from "./price-book-model";
import { TestRunView } from "./TestRunView";
import { Banner, ProblemBanner } from "./ui";

/** Whether the editor holds changes that are not saved yet (compared as content, not as typed text). */
export function hasUnsavedChanges(draft: PriceBookDraft, saved: PriceBookContent | null, savedSummary: string, summary: string): boolean {
  if (summary.trim() !== savedSummary.trim()) return true;
  if (saved === null) return true;
  const built = contentFromModel(draft);
  return !built.ok || canonicalJson(built.content) !== canonicalJson(saved);
}

/**
 * A draft price book version's working area: the editor with its Save button, and the side column
 * the page gives it (sending for approval, discarding). A new draft (no versionId) is created on
 * the first save and opens its own page. The editor's own checks run first; the API's 422 problems
 * are shown at their fields too. While there are unsaved changes the side column says so, because
 * the test run and the submission concern the saved version.
 */
export function DraftWorkspace({
  locale,
  serviceCode,
  versionId,
  lockVersion,
  market,
  saved,
  initial,
  savedSummary,
  serviceVariants,
  saveAction,
  side,
  before,
}: {
  locale: Locale;
  serviceCode: string;
  versionId: string | null;
  lockVersion: number | null;
  /** The market the page was rendered for; the server action refuses to act in another one. */
  market: string;
  /** The saved content (null for a new draft). */
  saved: PriceBookContent | null;
  /** The model the editor starts from. */
  initial: PriceBookDraft;
  savedSummary: string;
  serviceVariants: readonly string[];
  saveAction: ServerAction;
  /** The side column (sending for approval, discarding), rendered by the page. */
  side: ReactNode;
  /** Shown above the editor: the comparison and the test run of the saved version. */
  before?: ReactNode;
}) {
  const t = createTranslator(locale, "adminCatalogue");
  const [draft, setDraft] = useState<PriceBookDraft>(initial);
  const [summary, setSummary] = useState(savedSummary);
  const [localErrors, setLocalErrors] = useState<readonly InputError[]>([]);
  const { outcome, pending, frozen, send } = useAttempt(saveAction);
  // When the page comes back with another saved version (someone else's change after a 409
  // concurrent-change, or this save), the editor starts again from it: edits made against the
  // old version are never sent with the new lockVersion. The outcome (the message) is kept.
  const [base, setBase] = useState(lockVersion);
  if (base !== lockVersion) {
    setBase(lockVersion);
    setDraft(initial);
    setSummary(savedSummary);
    setLocalErrors([]);
  }
  const dirty = hasUnsavedChanges(draft, saved, savedSummary, summary);
  const errors: readonly InputError[] = [...localErrors, ...(outcome.status === "failed" ? outcome.errors : [])];
  const shown: ActionOutcome = localErrors.length > 0 ? { status: "failed", attempt: null, kind: "invalidForm", retryable: false, correlationId: null, errors: localErrors, testRun: null } : outcome;

  return (
    <div className={styles.columns}>
      <div className={styles.main}>
      {before}
      <form
        className={styles.main}
        action={(formData) => {
          if (frozen) {
            send([]);
            return;
          }
          const built = contentFromModel(draft);
          if (!built.ok) {
            setLocalErrors(built.errors);
            return;
          }
          setLocalErrors([]);
          formData.set("content", JSON.stringify(built.content));
          send(fieldsOf(formData));
        }}
      >
        <input type="hidden" name="serviceCode" value={serviceCode} />
        <input type="hidden" name="market" value={market} />
        <input type="hidden" name="versionId" value={versionId ?? ""} />
        <input type="hidden" name="lockVersion" value={lockVersion ?? ""} />
        <fieldset disabled={frozen} className={styles.contents}>
        <div className={styles.field}>
          <label htmlFor="change-summary" className="text-label-m">
            {t("editor.changeSummary")}
          </label>
          <input
            id="change-summary"
            name="changeSummary"
            maxLength={500}
            className={`text-body-m ${styles.input}`}
            value={summary}
            onChange={(event) => setSummary(event.target.value)}
          />
          <span className={`text-body-s ${styles.secondary}`}>{t("editor.changeSummaryHint")}</span>
        </div>
        <PriceBookEditor locale={locale} draft={draft} errors={errors} onChange={setDraft} serviceVariants={serviceVariants} />
        </fieldset>
        <ProblemBanner locale={locale} outcome={shown} testRun={shown.status === "failed" && shown.testRun !== null ? <TestRunView locale={locale} run={shown.testRun} /> : undefined} />
        {frozen ? (
          <RetryNotice locale={locale} pending={pending} />
        ) : (
        <div className={styles.buttonRow}>
          <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending || (!dirty && versionId !== null)}>
            {versionId === null ? t("editor.create") : t("editor.save")}
          </button>
          {dirty && versionId !== null ? (
            <span className={`text-body-s ${styles.secondary}`} role="status">
              {t("editor.unsaved")}
            </span>
          ) : null}
        </div>
        )}
      </form>
      </div>
      <aside className={styles.side}>
        {side}
        {dirty && versionId !== null ? (
          <Banner tone="info" title={t("editor.unsavedTitle")}>
            {t("editor.unsavedBody")}
          </Banner>
        ) : null}
      </aside>
    </div>
  );
}

/** The model of a saved version, for the editor's first render. */
export function initialDraft(content: PriceBookContent): PriceBookDraft {
  return modelFromContent(content);
}
