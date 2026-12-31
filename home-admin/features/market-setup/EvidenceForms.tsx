"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";
import { useId } from "react";

import { ActionForm, errorsOf, TextArea, TextField, type ServerAction } from "./ActionForm";
import type { MarketPackItem } from "./api";
import styles from "./market-setup.module.css";

/**
 * The evidence forms of one EVIDENCE item (checklist frame, "Record evidence"): record it as done,
 * or as not applicable where the item allows it (`notApplicableAllowed`, Q10), and withdraw what
 * was recorded, with a reason. The lockVersion is the recorded evidence's; it is left out while the
 * item is MISSING (markets.yaml recordAdminMarketPackEvidence).
 */
export function EvidenceForms({
  locale,
  market,
  item,
  actions,
}: {
  locale: Locale;
  market: string;
  item: Pick<MarketPackItem, "code" | "status" | "notApplicableAllowed" | "evidence">;
  actions: { record: ServerAction; withdraw: ServerAction };
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  const outcomeId = useId();
  const hidden: Record<string, string | number> = { market, item: item.code };
  if (item.evidence !== undefined) hidden.lockVersion = item.evidence.lockVersion;
  return (
    <details className={styles.details}>
      <summary className={`text-label-m ${styles.link}`}>{item.evidence === undefined ? t("evidence.record") : t("evidence.change")}</summary>
      <ActionForm locale={locale} action={actions.record} hidden={hidden}>
        {({ pending, outcome }) => (
          <>
            <div className={styles.field}>
              <label htmlFor={outcomeId} className="text-label-m">
                {t("evidence.outcome")}
              </label>
              <select id={outcomeId} name="outcome" defaultValue={item.evidence?.outcome ?? "RECORDED"} className={`text-body-m ${styles.select}`}>
                <option value="RECORDED">{t("status.item", { status: "RECORDED" })}</option>
                {item.notApplicableAllowed ? <option value="NOT_APPLICABLE">{t("status.item", { status: "NOT_APPLICABLE" })}</option> : null}
              </select>
            </div>
            <TextField
              locale={locale}
              name="reference"
              label={t("evidence.reference")}
              hint={t("evidence.referenceHint")}
              errors={errorsOf(outcome)}
              required
              maxLength={200}
              defaultValue={item.evidence?.reference}
            />
            <TextArea locale={locale} name="note" label={t("evidence.note")} errors={errorsOf(outcome)} maxLength={1000} />
            <div>
              <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending}>
                {t("evidence.save")}
              </button>
            </div>
          </>
        )}
      </ActionForm>
      {item.evidence === undefined ? null : (
        <ActionForm locale={locale} action={actions.withdraw} hidden={{ market, item: item.code, lockVersion: item.evidence.lockVersion }}>
          {({ pending, outcome }) => (
            <>
              <TextArea locale={locale} name="reason" label={t("evidence.withdrawReason")} errors={errorsOf(outcome)} required />
              <div>
                <button type="submit" className={`text-label-l ${styles.buttonDanger}`} disabled={pending}>
                  {t("evidence.withdraw")}
                </button>
              </div>
            </>
          )}
        </ActionForm>
      )}
    </details>
  );
}
