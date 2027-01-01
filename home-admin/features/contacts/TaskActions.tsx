"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";

import requestStyles from "@/features/requests/requests.module.css";

import { ActionForm, type ServerAction } from "./ActionForm";
import { LIMITS } from "./commands";
import { errorsAt, FieldError } from "./ui";

/**
 * Complete a task with an optional note, or give it to another staff user (communications.yaml
 * completeAdminFollowUpTask, reassignAdminFollowUpTask). Each form carries the task's lockVersion
 * and the page's market. A refused reassignment (422 owner_not_eligible) is named at the field and
 * in the page's notice.
 */
export function TaskActions({
  locale,
  market,
  taskId,
  lockVersion,
  actions,
}: {
  locale: Locale;
  market: string;
  taskId: string;
  lockVersion: number;
  actions: { readonly complete: ServerAction; readonly reassign: ServerAction };
}) {
  const t = createTranslator(locale, "adminContacts");
  const hidden = { market, taskId, lockVersion };
  return (
    <div className={requestStyles.buttonRow}>
      <details className={requestStyles.details}>
        <summary className="text-label-l">{t("complete.open")}</summary>
        <ActionForm locale={locale} action={actions.complete} hidden={hidden}>
          {({ pending, outcome }) => {
            const errors = errorsAt(outcome, "/note");
            return (
              <>
                <div className={requestStyles.field}>
                  <label htmlFor={`complete-note-${taskId}`} className="text-label-m">
                    {t("complete.note")}
                  </label>
                  <textarea
                    id={`complete-note-${taskId}`}
                    name="note"
                    maxLength={LIMITS.note}
                    className={`text-body-m ${requestStyles.textarea}`}
                    aria-invalid={errors.length > 0 ? true : undefined}
                    aria-describedby={errors.length > 0 ? `complete-note-${taskId}-error` : `complete-note-${taskId}-hint`}
                  />
                  <p id={`complete-note-${taskId}-hint`} className={`text-body-s ${requestStyles.secondary}`}>
                    {t("complete.noteHint")}
                  </p>
                  <FieldError locale={locale} id={`complete-note-${taskId}-error`} errors={errors} />
                </div>
                <div>
                  <button type="submit" className={`text-label-l ${requestStyles.button}`} disabled={pending}>
                    {t("complete.submit")}
                  </button>
                </div>
              </>
            );
          }}
        </ActionForm>
      </details>
      <details className={requestStyles.details}>
        <summary className="text-label-l">{t("reassign.open")}</summary>
        <ActionForm locale={locale} action={actions.reassign} hidden={hidden}>
          {({ pending, outcome }) => {
            const errors = errorsAt(outcome, "/ownerId");
            return (
              <>
                <div className={requestStyles.field}>
                  <label htmlFor={`reassign-owner-${taskId}`} className="text-label-m">
                    {t("reassign.owner")}
                  </label>
                  <input
                    id={`reassign-owner-${taskId}`}
                    name="ownerId"
                    type="text"
                    required
                    autoComplete="off"
                    spellCheck={false}
                    className={`text-body-m ${requestStyles.input}`}
                    aria-invalid={errors.length > 0 ? true : undefined}
                    aria-describedby={errors.length > 0 ? `reassign-owner-${taskId}-error` : `reassign-owner-${taskId}-hint`}
                  />
                  <p id={`reassign-owner-${taskId}-hint`} className={`text-body-s ${requestStyles.secondary}`}>
                    {t("reassign.ownerHint")}
                  </p>
                  <FieldError locale={locale} id={`reassign-owner-${taskId}-error`} errors={errors} />
                </div>
                <div>
                  <button type="submit" className={`text-label-l ${requestStyles.buttonSecondary}`} disabled={pending}>
                    {t("reassign.submit")}
                  </button>
                </div>
              </>
            );
          }}
        </ActionForm>
      </details>
    </div>
  );
}
