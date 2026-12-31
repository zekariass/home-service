import { createTranslator, type Locale } from "@home-service/i18n/website";
import type { ReactNode } from "react";

import { FocusTarget } from "@/components/ui/FocusTarget";
import { Notice, buttonClass, ui } from "@/components/ui/ui";
import type { Checkout, InvoiceItem } from "@/lib/api/billing";
import { formatDecimal, formatMoney } from "@/lib/format/money";

import { isFinal, lastUnsuccessfulAttempt, methodNameOf, pendingAttempt, type ReloadNotice } from "./model";
import styles from "./Payments.module.css";

export function itemLabel(locale: Locale, item: InvoiceItem): string {
  return createTranslator(locale, "websitePayments")(`item.${item}`);
}

/** The invoice's lines as the checkout shows them: what is being paid for, with the API's amounts. */
export function CheckoutLines({ locale, checkout }: { locale: Locale; checkout: Checkout }) {
  const t = createTranslator(locale, "websitePayments");
  const { invoice } = checkout;
  if (invoice.lines.length === 0) return null;
  return (
    <table className={styles.lines}>
      <caption className="visually-hidden">{t("checkout.lines")}</caption>
      <thead>
        <tr className="text-label-m">
          <th scope="col">{t("lines.item")}</th>
          <th scope="col" className={styles.number}>
            {t("lines.quantity")}
          </th>
          <th scope="col" className={styles.number}>
            {t("lines.amount")}
          </th>
        </tr>
      </thead>
      <tbody className="text-body-m">
        {invoice.lines.map((line) => (
          <tr key={line.lineNumber}>
            <td>{itemLabel(locale, line.item)}</td>
            <td className={styles.number}>{formatDecimal(locale, String(line.quantity))}</td>
            <td className={styles.number}>{formatMoney(locale, line.amount)}</td>
          </tr>
        ))}
      </tbody>
      <tfoot className="text-label-l">
        <tr>
          <th scope="row" colSpan={2}>
            {t("lines.total")}
          </th>
          <td className={styles.number}>{formatMoney(locale, invoice.total)}</td>
        </tr>
      </tfoot>
    </table>
  );
}

/** The amount to pay, as the API sent it (`amountToPay`, else the invoice's balance), and the invoice. */
export function CheckoutSummary({ locale, checkout, due }: { locale: Locale; checkout: Checkout; due: string | null }) {
  const t = createTranslator(locale, "websitePayments");
  const amount = checkout.amountToPay ?? checkout.invoice.balance;
  return (
    <div className={styles.summary}>
      <p className={`text-label-m ${ui.hint}`}>{checkout.state === "PAID" ? t("checkout.amountPaid") : t("checkout.amountToPay")}</p>
      <p className={`text-title-m ${styles.amount}`}>{formatMoney(locale, checkout.state === "PAID" ? checkout.invoice.total : amount)}</p>
      <p className={`text-body-m ${ui.hint}`}>
        {checkout.invoice.number !== undefined ? t("checkout.invoice", { number: checkout.invoice.number }) : t("checkout.invoiceNoNumber")}
        {due !== null && checkout.state !== "PAID" ? ` · ${t("checkout.due", { date: due })}` : ""}
      </p>
    </div>
  );
}

/** A notice after the checkout was read again because the start was refused (actions: RELOAD_ERRORS). */
export function ReloadNoticeView({ locale, notice }: { locale: Locale; notice: ReloadNotice | null }) {
  const t = createTranslator(locale, "websitePayments");
  if (notice === null) return null;
  return (
    <FocusTarget focusKey={notice}>
      <Notice tone="warning" role="alert">
        <p>{t(`reload.${notice}`)}</p>
      </Notice>
    </FocusTarget>
  );
}

/**
 * The checkout's state (billing.yaml CHECKOUT STATE, Design §10.5): what can be paid now. The
 * server decides the state; this only shows it. `form` is the pay form, shown when a payment can
 * start (PAYABLE, or IN_PROGRESS while the waiting request only awaits the customer: "I didn't get
 * the prompt", a change of method). `attemptHref` is the waiting screen of an attempt.
 */
export function CheckoutState({ locale, checkout, form, attemptHref, paidAction }: { locale: Locale; checkout: Checkout; form: ReactNode; attemptHref: (attemptId: string) => string; paidAction: ReactNode }) {
  const t = createTranslator(locale, "websitePayments");
  const methods = checkout.methods;
  const name = (code: string) => methodNameOf(locale, code, methods);
  const notices = (
    <>
      {checkout.earlierPaymentUnderReview === true && <Notice tone="info">{t("checkout.earlierUnderReview")}</Notice>}
      {checkout.earlierPaymentReversed === true && <Notice tone="warning">{t("checkout.earlierReversed")}</Notice>}
    </>
  );
  switch (checkout.state) {
    case "PAID": {
      const stillOpen = checkout.attempts.some((attempt) => !isFinal(attempt.status));
      return (
        <>
          <Notice tone="success" title={t("checkout.paidTitle")} role="status">
            <p>{t("checkout.paidBody")}</p>
            {stillOpen && <p>{t("checkout.paidOpenRequests")}</p>}
          </Notice>
          {paidAction}
        </>
      );
    }
    case "NOT_PAYABLE":
      return (
        <Notice tone="info" title={t("checkout.notPayableTitle")} role="status">
          <p>{t(`notPayable.${checkout.notPayableReason ?? "INVOICE_CLOSED"}`)}</p>
        </Notice>
      );
    case "IN_PROGRESS": {
      const pending = pendingAttempt(checkout);
      const moving = pending !== null && (pending.status === "PROCESSING" || pending.status === "VERIFICATION_PENDING");
      return (
        <>
          {notices}
          <Notice tone="warning" title={t("checkout.inProgressTitle")} role="status">
            <p>{pending === null ? t("checkout.inProgressBody") : t("checkout.inProgressMethod", { method: name(pending.method), amount: formatMoney(locale, pending.amount) })}</p>
            <p>{moving ? t("checkout.inProgressMoving") : t("checkout.inProgressSwitch")}</p>
            {pending !== null && (
              <a href={attemptHref(pending.id)} className={buttonClass("secondary")}>
                {t("checkout.seeProgress")}
              </a>
            )}
          </Notice>
          {!moving && checkout.amountToPay !== undefined && methods.length > 0 && form}
        </>
      );
    }
    case "PAYABLE": {
      const last = lastUnsuccessfulAttempt(checkout);
      return (
        <>
          {notices}
          {last !== null && (
            <Notice tone="warning" role="status">
              <p>
                {last.status === "FAILED"
                  ? t("checkout.lastFailed", { method: name(last.method), reason: t(`attempt.failed.${last.failureReason ?? "OTHER"}`) })
                  : last.status === "EXPIRED"
                    ? t("checkout.lastExpired", { method: name(last.method) })
                    : t("checkout.lastCancelled", { method: name(last.method) })}
              </p>
            </Notice>
          )}
          {methods.length > 0 && checkout.amountToPay !== undefined ? form : <Notice tone="info">{t("notPayable.NO_METHOD_AVAILABLE")}</Notice>}
        </>
      );
    }
  }
}
