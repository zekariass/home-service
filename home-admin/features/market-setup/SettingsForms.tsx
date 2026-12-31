"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useId } from "react";

import { ActionForm, EffectiveTime, errorsOf, TextArea, TextField, type ServerAction } from "./ActionForm";
import type { InputError } from "./api";
import styles from "./market-setup.module.css";
import { fieldErrorText } from "./ui";

/*
 * The forms of a settings section's versions (markets.yaml SETTINGS SECTIONS): save a draft, publish
 * it or send it for approval, the checker's decision, discard a draft and cancel a scheduled
 * version. Each runs one server action through ActionForm (Idempotency-Key per user action,
 * lockVersion from the page); a 409 concurrent-change renders the page again with the new state.
 */

export type VersionRef = {
  readonly market: string;
  readonly section: string;
  readonly versionId: string;
  readonly lockVersion: number;
};

/**
 * A draft's whole content as JSON (createAdminMarketSettingsDraft or updateAdminMarketSettingsDraft).
 * The backend validates it against the section's schema; the problems come back with their JSON
 * pointers. Credentials are only secret names (`markets/<code>/...`), never values.
 */
export function DraftForm({
  locale,
  market,
  section,
  version,
  initialContent,
  action,
}: {
  locale: Locale;
  market: string;
  section: string;
  /** The draft to edit; null for a new draft. */
  version: { readonly versionId: string; readonly lockVersion: number; readonly changeSummary?: string } | null;
  initialContent: string;
  action: ServerAction;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const id = useId();
  const hidden: Record<string, string | number> = version === null ? { market, section, versionId: "" } : { market, section, versionId: version.versionId, lockVersion: version.lockVersion };
  return (
    <ActionForm locale={locale} action={action} hidden={hidden}>
      {({ pending, outcome }) => {
        const errors = errorsOf(outcome);
        const contentErrors = errors.filter((error) => error.pointer === "/content" || error.pointer.startsWith("/content/"));
        return (
          <>
            <div className={styles.field}>
              <label htmlFor={id} className="text-label-m">
                {t("draft.content")}
              </label>
              <textarea
                id={id}
                name="content"
                required
                spellCheck={false}
                defaultValue={initialContent}
                aria-invalid={contentErrors.length > 0}
                aria-describedby={`${id}-note`}
                className={`text-body-s ${styles.textarea} ${styles.codeEditor}`}
              />
              <ContentNote locale={locale} id={`${id}-note`} errors={contentErrors} hint={t("draft.contentHint", { market })} />
            </div>
            <TextField locale={locale} name="changeSummary" label={t("draft.changeSummary")} errors={errors} defaultValue={version?.changeSummary} />
            <div>
              <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
                {version === null ? t("draft.create") : t("draft.save")}
              </button>
            </div>
          </>
        );
      }}
    </ActionForm>
  );
}

function ContentNote({ locale, id, errors, hint }: { locale: Locale; id: string; errors: readonly InputError[]; hint: string }) {
  if (errors.length === 0) {
    return (
      <span id={id} className={`text-body-s ${styles.secondary}`}>
        {hint}
      </span>
    );
  }
  return (
    <ul id={id} className={`text-body-s ${styles.errorList} ${styles.fieldError}`}>
      {errors.map((error, index) => (
        <li key={`${error.pointer}-${index}`}>{fieldErrorText(locale, error)}</li>
      ))}
    </ul>
  );
}

/** Publishes a draft now or from a time in the market's zone (publishAdminMarketSettingsVersion). */
export function PublishForm({ locale, version, timeZone, action }: { locale: Locale; version: VersionRef; timeZone: string; action: ServerAction }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <ActionForm locale={locale} action={action} hidden={version}>
      {({ pending, outcome }) => (
        <>
          <EffectiveTime locale={locale} timeZone={timeZone} errors={errorsOf(outcome)} label={t("version.effectiveFrom")} hint={t("version.effectiveFromHint")} />
          <button type="submit" className={`text-label-l ${styles.button} ${styles.wide}`} disabled={pending}>
            {t("version.publish")}
          </button>
        </>
      )}
    </ActionForm>
  );
}

/** Sends a draft for a checker's approval (submitAdminMarketSettingsVersion), with a note. */
export function SubmitForm({ locale, version, timeZone, action }: { locale: Locale; version: VersionRef; timeZone: string; action: ServerAction }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <ActionForm locale={locale} action={action} hidden={version}>
      {({ pending, outcome }) => (
        <>
          <EffectiveTime locale={locale} timeZone={timeZone} errors={errorsOf(outcome)} label={t("version.effectiveFrom")} hint={t("version.effectiveFromHint")} />
          <TextArea locale={locale} name="note" label={t("version.submitNote")} errors={errorsOf(outcome)} />
          <button type="submit" className={`text-label-l ${styles.button} ${styles.wide}`} disabled={pending}>
            {t("version.submit")}
          </button>
        </>
      )}
    </ActionForm>
  );
}

/** A form with a reason and one button: discard a draft (reason optional), cancel a scheduled version (required). */
export function ReasonForm({
  locale,
  version,
  action,
  button,
  reasonLabel,
  reasonRequired,
  tone,
  extra,
}: {
  locale: Locale;
  version: VersionRef;
  action: ServerAction;
  button: string;
  reasonLabel: string;
  reasonRequired: boolean;
  tone: "primary" | "secondary" | "danger";
  extra?: { readonly [name: string]: string };
}) {
  const buttonClass = tone === "danger" ? styles.buttonDanger : tone === "secondary" ? styles.buttonSecondary : styles.button;
  return (
    <ActionForm locale={locale} action={action} hidden={{ ...version, ...extra }}>
      {({ pending, outcome }) => (
        <>
          <TextArea locale={locale} name="reason" label={reasonLabel} required={reasonRequired} errors={errorsOf(outcome)} />
          <button type="submit" className={`text-label-l ${buttonClass} ${styles.wide}`} disabled={pending}>
            {button}
          </button>
        </>
      )}
    </ActionForm>
  );
}

/** The checker's approve and reject (decideAdminMarketSettingsVersion); a rejection needs a reason. */
export function DecideForms({ locale, version, action }: { locale: Locale; version: VersionRef; action: ServerAction }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <div className={styles.subRows}>
      <ReasonForm locale={locale} version={version} action={action} button={t("version.approve")} reasonLabel={t("version.approveNote")} reasonRequired={false} tone="primary" extra={{ decision: "APPROVE" }} />
      <ReasonForm locale={locale} version={version} action={action} button={t("version.reject")} reasonLabel={t("version.rejectReason")} reasonRequired tone="danger" extra={{ decision: "REJECT" }} />
    </div>
  );
}
