import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Breadcrumbs, DetailRows } from "@/components/ui/details";
import { Chip, Notice, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import orderStyles from "@/features/orders/Orders.module.css";
import type { CustomerReceipt, CustomerReceiptSummary, PaymentMethod } from "@/lib/api/billing";
import { formatMoney } from "@/lib/format/money";
import { instantDateText, instantTimeText } from "@/lib/format/when";

import { PaymentsNav, type DateDisplay } from "./InvoicesView";
import { methodNameOf, RECEIPT_STATUS_CHIP } from "./model";
import { invoicePath, receiptPath, receiptsPath } from "./paths";
import payStyles from "./Payments.module.css";

/** The receipts list (Figma 40:1379, "Receipt" actions): one per confirmed payment. */
export function ReceiptListView({ locale, receipts, nextCursor, methods, dates }: { locale: Locale; receipts: readonly CustomerReceiptSummary[]; nextCursor: string | null; methods: readonly PaymentMethod[]; dates: DateDisplay }) {
  const t = createTranslator(locale, "websitePayments");
  return (
    <>
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{t("invoices.title")}</h1>
      </div>
      <PaymentsNav locale={locale} current="receipts" />
      {receipts.length === 0 ? (
        <p className="text-body-m">{t("receipts.empty")}</p>
      ) : (
        <div className={`${ui.card} ${orderStyles.tableCard}`}>
          <table className={orderStyles.table}>
            <caption className="visually-hidden">{t("receipts.caption")}</caption>
            <thead>
              <tr className="text-label-m">
                <th scope="col">{t("receipts.number")}</th>
                <th scope="col">{t("receipts.date")}</th>
                <th scope="col">{t("receipts.method")}</th>
                <th scope="col">{t("receipts.amount")}</th>
                <th scope="col">{t("receipts.status")}</th>
              </tr>
            </thead>
            <tbody>
              {receipts.map((receipt) => {
                const chip = RECEIPT_STATUS_CHIP[receipt.paymentStatus];
                return (
                  <tr key={receipt.id}>
                    <th scope="row" className="text-label-l">
                      <Link href={receiptPath(locale, receipt.id)} className={orderStyles.rowLink}>
                        {receipt.number ?? receipt.reference}
                      </Link>
                    </th>
                    <td className="text-body-m">{instantDateText(locale, receipt.issuedAt, dates.timeZone, dates.display)}</td>
                    <td className="text-body-m">{methodNameOf(locale, receipt.method, methods)}</td>
                    <td className="text-label-l">{formatMoney(locale, receipt.amount)}</td>
                    <td>
                      <Chip tone={chip.tone} icon={chip.icon}>
                        {t(`receiptStatus.${receipt.paymentStatus}`)}
                      </Chip>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      {nextCursor !== null && (
        <Link href={`${receiptsPath(locale)}?cursor=${encodeURIComponent(nextCursor)}`} className={`text-label-m ${orderStyles.titleLink}`}>
          {t("receipts.more")}
        </Link>
      )}
    </>
  );
}

/**
 * One receipt. Its `number`, `seller` and `taxLines` are absent until the market's receipt rules
 * are configured (billing.yaml CustomerReceipt, Q7): then the page is titled a payment confirmation
 * and says that the receipt's details follow.
 * OPEN-QUESTION (billing.yaml Q7; listed in the P1.W1c pull request): what a receipt must show
 * in each market (fiscal number, seller, tax lines) is not decided; this page shows what the API
 * sends and nothing it does not.
 */
export function ReceiptView({ locale, receipt, methods, dates }: { locale: Locale; receipt: CustomerReceipt; methods: readonly PaymentMethod[]; dates: DateDisplay }) {
  const t = createTranslator(locale, "websitePayments");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const chip = RECEIPT_STATUS_CHIP[receipt.paymentStatus];
  const confirmation = receipt.number === undefined;
  const title = confirmation ? t("receipt.confirmationTitle", { reference: receipt.reference }) : t("receipt.title", { number: receipt.number! });
  const confirmed = `${instantDateText(locale, receipt.confirmedAt, dates.timeZone, dates.display)} · ${instantTimeText(locale, receipt.confirmedAt, dates.timeZone, dates.display)}`;
  const rows = [
    { label: t("receipt.amount"), value: <strong>{formatMoney(locale, receipt.amount)}</strong> },
    { label: t("receipt.method"), value: `${methodNameOf(locale, receipt.method, methods)} · ${t(`group.${receipt.methodGroup}`)}` },
    { label: t("receipt.confirmed"), value: confirmed },
    { label: t("receipt.issued"), value: instantDateText(locale, receipt.issuedAt, dates.timeZone, dates.display) },
    { label: t("receipt.reference"), value: receipt.reference },
  ];
  return (
    <>
      <Breadcrumbs
        label={requests("breadcrumbs")}
        crumbs={[{ label: account("overview.title"), href: `/${locale}/account` }, { label: t("invoices.title"), href: receiptsPath(locale) }, { label: receipt.number ?? receipt.reference }]}
      />
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{title}</h1>
        <Chip tone={chip.tone} icon={chip.icon}>
          {t(`receiptStatus.${receipt.paymentStatus}`)}
        </Chip>
      </div>
      {confirmation && <Notice tone="info">{t("receipt.confirmationNote")}</Notice>}
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="receipt-details-title">
        <h2 id="receipt-details-title" className="text-title-s">
          {t("receipt.details")}
        </h2>
        <DetailRows rows={rows} />
      </section>
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="receipt-allocations-title">
        <h2 id="receipt-allocations-title" className="text-title-s">
          {t("receipt.allocations")}
        </h2>
        <ul className={orderStyles.orderList}>
          {receipt.allocations.map((allocation) => (
            <li key={allocation.invoiceId} className={orderStyles.orderItem}>
              <Link href={invoicePath(locale, allocation.invoiceId)} className={`text-label-l ${orderStyles.titleLink}`}>
                {t("receipt.invoice", { number: allocation.invoiceNumber })}
              </Link>
              <span className="text-label-l">{formatMoney(locale, allocation.amount)}</span>
            </li>
          ))}
        </ul>
      </section>
      {receipt.seller !== undefined && (
        <section className={`${ui.card} ${styles.section}`} aria-labelledby="receipt-seller-title">
          <h2 id="receipt-seller-title" className="text-title-s">
            {t("receipt.seller")}
          </h2>
          <DetailRows
            rows={[
              { label: t("receipt.sellerName"), value: receipt.seller.legalName },
              { label: t("receipt.sellerTaxNumber"), value: receipt.seller.taxRegistrationNumber },
              ...(receipt.seller.address !== undefined ? [{ label: t("receipt.sellerAddress"), value: receipt.seller.address }] : []),
            ]}
          />
        </section>
      )}
      {receipt.taxLines !== undefined && receipt.taxLines.length > 0 && (
        <section className={`${ui.card} ${styles.section}`} aria-labelledby="receipt-tax-title">
          <h2 id="receipt-tax-title" className="text-title-s">
            {t("receipt.tax")}
          </h2>
          <table className={payStyles.lines}>
            <thead>
              <tr className="text-label-m">
                <th scope="col">{t("receipt.taxCode")}</th>
                <th scope="col" className={payStyles.number}>
                  {t("receipt.taxRate")}
                </th>
                <th scope="col" className={payStyles.number}>
                  {t("receipt.taxable")}
                </th>
                <th scope="col" className={payStyles.number}>
                  {t("receipt.taxAmount")}
                </th>
              </tr>
            </thead>
            <tbody className="text-body-m">
              {receipt.taxLines.map((line) => (
                <tr key={line.taxCode}>
                  <td>{line.taxCode}</td>
                  <td className={payStyles.number}>{t("receipt.percent", { rate: line.ratePercent })}</td>
                  <td className={payStyles.number}>{formatMoney(locale, line.taxableAmount)}</td>
                  <td className={payStyles.number}>{formatMoney(locale, line.amount)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
    </>
  );
}
