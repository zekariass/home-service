"use client";

import { createTranslator, type Locale } from "@home-service/i18n/admin";

import type { ApprovalBlock, GoLiveRequestBlock } from "./access";
import { ActionForm, errorsOf, TextArea, type ServerAction } from "./ActionForm";
import styles from "./market-setup.module.css";

/** A super admin's go-live request (createAdminGoLiveRequest), with a note for the owner; disabled while `block` says why. */
export function RequestGoLiveForm({ locale, market, action, block }: { locale: Locale; market: string; action: ServerAction; block: GoLiveRequestBlock }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <ActionForm locale={locale} action={action} hidden={{ market }}>
      {({ pending, outcome }) => (
        <>
          <TextArea locale={locale} name="note" label={t("goLive.note")} hint={t("goLive.noteHint")} errors={errorsOf(outcome)} />
          <div>
            <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending || block !== null}>
              {t("goLive.requestButton")}
            </button>
          </div>
        </>
      )}
    </ActionForm>
  );
}

type RequestRef = { readonly market: string; readonly requestId: string; readonly lockVersion: number };

/** Withdraws a pending request (withdrawAdminGoLiveRequest), with a reason. */
export function WithdrawGoLiveForm({ locale, request, action }: { locale: Locale; request: RequestRef; action: ServerAction }) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <ActionForm locale={locale} action={action} hidden={request}>
      {({ pending, outcome }) => (
        <>
          <TextArea locale={locale} name="reason" label={t("goLive.withdrawReason")} errors={errorsOf(outcome)} required />
          <div>
            <button type="submit" className={`text-label-l ${styles.buttonSecondary}`} disabled={pending}>
              {t("goLive.withdrawButton")}
            </button>
          </div>
        </>
      )}
    </ActionForm>
  );
}

/**
 * The owner's decision (decideAdminGoLiveRequest), shown only when the API says this caller may
 * decide (access.ts `showsGoLiveDecision`). The approval sends `reviewedFingerprint`: the
 * fingerprint of the Market Pack this page showed, fixed when the page was rendered. Approval is
 * disabled while the pack shown is not complete or differs from the request's (`block`); the API
 * checks both again. A rejection needs a reason. The API asks for a fresh multi-factor sign-in
 * (401 step-up-required); until Q2 is settled the console only shows that answer.
 */
export function GoLiveDecisionForms({
  locale,
  request,
  reviewedFingerprint,
  block,
  action,
}: {
  locale: Locale;
  request: RequestRef;
  reviewedFingerprint: string;
  block: ApprovalBlock;
  action: ServerAction;
}) {
  const t = createTranslator(locale, "adminMarketSetup");
  return (
    <div className={styles.subRows}>
      <p className={`text-body-s ${styles.secondary}`}>{t("goLive.stepUpHint")}</p>
      <ActionForm locale={locale} action={action} hidden={{ ...request, decision: "APPROVE", reviewedFingerprint }}>
        {({ pending, outcome }) => (
          <>
            <TextArea locale={locale} name="reason" label={t("goLive.approveNote")} errors={errorsOf(outcome)} />
            {block === null ? null : <p className={`text-body-s ${styles.fieldError}`}>{t("goLive.approvalBlock", { block })}</p>}
            <div>
              <button type="submit" className={`text-label-l ${styles.button}`} disabled={pending || block !== null}>
                {t("goLive.approveButton")}
              </button>
            </div>
          </>
        )}
      </ActionForm>
      <ActionForm locale={locale} action={action} hidden={{ ...request, decision: "REJECT" }}>
        {({ pending, outcome }) => (
          <>
            <TextArea locale={locale} name="reason" label={t("goLive.rejectReason")} errors={errorsOf(outcome)} required />
            <div>
              <button type="submit" className={`text-label-l ${styles.buttonDanger}`} disabled={pending}>
                {t("goLive.rejectButton")}
              </button>
            </div>
          </>
        )}
      </ActionForm>
    </div>
  );
}
