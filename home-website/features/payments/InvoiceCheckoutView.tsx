import { createTranslator, type Locale } from "@home-service/i18n/website";

import { Breadcrumbs } from "@/components/ui/details";
import { buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import type { Checkout } from "@/lib/api/billing";
import { instantDateText } from "@/lib/format/when";

import { startInvoicePayment } from "./actions";
import { CheckoutLines, CheckoutState, CheckoutSummary, ReloadNoticeView } from "./CheckoutView";
import type { DateDisplay } from "./InvoicesView";
import { payMethodGroups, type PayFormState, type ReloadNotice } from "./model";
import { attemptPath, checkoutPath, invoicePath, invoicesPath, receiptsPath } from "./paths";
import { PayForm } from "./PayForm";

/**
 * Figma "Customer web / Checkout" (38:1012) and "Choose method" (41:61): paying one invoice from
 * the account. The checkout's state decides what is shown (CheckoutView); the pay form starts an
 * attempt (actions.ts startInvoicePayment).
 */
export function InvoiceCheckoutView({
  locale,
  invoiceId,
  checkout,
  notice,
  method,
  phone,
  initialKey,
  dates,
  initialState,
}: {
  locale: Locale;
  invoiceId: string;
  checkout: Checkout;
  notice: ReloadNotice | null;
  /** The method to choose first ("I didn't get the prompt"), if the checkout offers it. */
  method: string | null;
  phone: string;
  initialKey: string;
  dates: DateDisplay;
  /** Tests only: the pay form's state before the first submission. */
  initialState?: PayFormState;
}) {
  const t = createTranslator(locale, "websitePayments");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const number = checkout.invoice.number;
  const due = checkout.invoice.dueAt === undefined ? null : instantDateText(locale, checkout.invoice.dueAt, dates.timeZone, dates.display);
  const lastMethod = checkout.attempts[0]?.method ?? null;
  const offered = (code: string | null) => (code !== null && checkout.methods.some((candidate) => candidate.code === code) ? code : null);
  const form =
    checkout.amountToPay === undefined ? null : (
      <PayForm
        locale={locale}
        action={startInvoicePayment}
        hidden={{ locale, invoiceId }}
        groups={payMethodGroups(locale, checkout.methods)}
        amountToPay={checkout.amountToPay}
        initialKey={initialKey}
        defaultMethod={offered(method) ?? offered(lastMethod)}
        defaultPhone={phone}
        returnTo={checkoutPath(locale, invoiceId)}
        restartHref={checkoutPath(locale, invoiceId)}
        {...(initialState !== undefined ? { initialState } : {})}
      />
    );
  return (
    <>
      <Breadcrumbs
        label={requests("breadcrumbs")}
        crumbs={[
          { label: account("overview.title"), href: `/${locale}/account` },
          { label: t("invoices.title"), href: invoicesPath(locale) },
          { label: number ?? t("checkout.invoiceNoNumber"), href: invoicePath(locale, invoiceId) },
          { label: t("checkout.crumb") },
        ]}
      />
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{number !== undefined ? t("checkout.title", { number }) : t("checkout.titleNoNumber")}</h1>
      </div>
      <ReloadNoticeView locale={locale} notice={notice} />
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="checkout-summary-title">
        <h2 id="checkout-summary-title" className="visually-hidden">
          {t("checkout.summary")}
        </h2>
        <CheckoutSummary locale={locale} checkout={checkout} due={due} />
        <CheckoutLines locale={locale} checkout={checkout} />
      </section>
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="checkout-pay-title">
        <h2 id="checkout-pay-title" className="visually-hidden">
          {t("checkout.payTitle")}
        </h2>
        <CheckoutState
          locale={locale}
          checkout={checkout}
          form={form}
          attemptHref={(attemptId) => attemptPath(locale, invoiceId, attemptId)}
          paidAction={
            <div className={styles.actions}>
              <a href={receiptsPath(locale)} className={buttonClass("secondary")}>
                {t("attempt.seeReceipts")}
              </a>
            </div>
          }
        />
      </section>
    </>
  );
}
