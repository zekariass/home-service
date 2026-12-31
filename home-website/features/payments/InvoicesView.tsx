import { createTranslator, type Locale } from "@home-service/i18n/website";
import Link from "next/link";

import { Breadcrumbs, DetailRows } from "@/components/ui/details";
import { Chip, buttonClass, ui } from "@/components/ui/ui";
import styles from "@/features/account/Account.module.css";
import orderStyles from "@/features/orders/Orders.module.css";
import type { CustomerInvoice, CustomerInvoiceSummary, PaymentMethod } from "@/lib/api/billing";
import { formatMoney } from "@/lib/format/money";
import { dateText, instantDateText, type DisplayPreferences } from "@/lib/format/when";

import { itemLabel } from "./CheckoutView";
import { INVOICE_STATUS_CHIP, invoiceIsPayable, isZeroAmount, methodName, RECEIPT_STATUS_CHIP } from "./model";
import { checkoutPath, invoicePath, invoicesPath, receiptPath, receiptsPath } from "./paths";
import payStyles from "./Payments.module.css";

/** How dates are shown: the customer's calendar, in the market's time zone. */
export interface DateDisplay {
  readonly display: DisplayPreferences;
  readonly timeZone: string;
}

/** The invoice filters of Figma 40:1379 ("All", "To pay", "Paid"); "Refunds and credits" has no list operation yet. */
export type InvoiceFilter = "all" | "toPay" | "paid";

export function invoiceFilterOf(value: unknown): InvoiceFilter {
  return value === "to-pay" ? "toPay" : value === "paid" ? "paid" : "all";
}

function filterHref(locale: Locale, filter: InvoiceFilter): string {
  const base = invoicesPath(locale);
  return filter === "toPay" ? `${base}?filter=to-pay` : filter === "paid" ? `${base}?filter=paid` : base;
}

/** What an invoice is for: its billing period, or that it is an additional invoice. */
function invoiceFor(locale: Locale, invoice: Pick<CustomerInvoiceSummary, "kind" | "periodStartsOn" | "periodEndsOn">, dates: DateDisplay): string {
  const t = createTranslator(locale, "websitePayments");
  if (invoice.periodStartsOn !== undefined && invoice.periodEndsOn !== undefined) {
    return t("invoices.period", { start: dateText(locale, invoice.periodStartsOn, dates.display), end: dateText(locale, invoice.periodEndsOn, dates.display) });
  }
  return t(`kind.${invoice.kind}`);
}

export function PaymentsNav({ locale, current }: { locale: Locale; current: "invoices" | "receipts" }) {
  const t = createTranslator(locale, "websitePayments");
  return (
    <nav aria-label={t("invoices.sections")}>
      <ul className={orderStyles.tabs}>
        {(["invoices", "receipts"] as const).map((section) => (
          <li key={section}>
            <Link href={section === "invoices" ? invoicesPath(locale) : receiptsPath(locale)} className={`text-label-l ${orderStyles.tab}`} aria-current={section === current ? "page" : undefined}>
              {t(`invoices.section.${section}`)}
            </Link>
          </li>
        ))}
      </ul>
    </nav>
  );
}

/** Figma "Customer web / Account / Invoices and receipts" (40:1379): the customer's invoices. */
export function InvoiceListView({ locale, filter, invoices, nextCursor, dates }: { locale: Locale; filter: InvoiceFilter; invoices: readonly CustomerInvoiceSummary[]; nextCursor: string | null; dates: DateDisplay }) {
  const t = createTranslator(locale, "websitePayments");
  return (
    <>
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{t("invoices.title")}</h1>
      </div>
      <PaymentsNav locale={locale} current="invoices" />
      <nav aria-label={t("invoices.filters")}>
        <ul className={payStyles.filters}>
          {(["all", "toPay", "paid"] as const).map((candidate) => (
            <li key={candidate}>
              <Link href={filterHref(locale, candidate)} className={`text-label-m ${payStyles.filter}`} aria-current={candidate === filter ? "page" : undefined}>
                {t(`invoices.filter.${candidate}`)}
              </Link>
            </li>
          ))}
        </ul>
      </nav>
      {invoices.length === 0 ? (
        <p className="text-body-m">{t(`invoices.empty.${filter}`)}</p>
      ) : (
        <div className={`${ui.card} ${orderStyles.tableCard}`}>
          <table className={orderStyles.table}>
            <caption className="visually-hidden">{t("invoices.caption")}</caption>
            <thead>
              <tr className="text-label-m">
                <th scope="col">{t("invoices.number")}</th>
                <th scope="col">{t("invoices.issued")}</th>
                <th scope="col">{t("invoices.for")}</th>
                <th scope="col">{t("invoices.amount")}</th>
                <th scope="col">{t("invoices.status")}</th>
                <th scope="col">
                  <span className="visually-hidden">{t("invoices.actions")}</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {invoices.map((invoice) => {
                const chip = INVOICE_STATUS_CHIP[invoice.status];
                const payable = invoiceIsPayable(invoice.status) && !isZeroAmount(invoice.balance.amount);
                return (
                  <tr key={invoice.id}>
                    <th scope="row" className="text-label-l">
                      <Link href={invoicePath(locale, invoice.id)} className={orderStyles.rowLink}>
                        {invoice.number}
                      </Link>
                    </th>
                    <td className="text-body-m">{instantDateText(locale, invoice.issuedAt, dates.timeZone, dates.display)}</td>
                    <td className="text-body-m">{invoiceFor(locale, invoice, dates)}</td>
                    <td>
                      <span className={`text-label-l ${orderStyles.block}`}>{formatMoney(locale, invoice.total)}</span>
                      {invoice.status === "PARTLY_PAID" && <span className={`text-body-s ${styles.secondary}`}>{t("invoices.balance", { amount: formatMoney(locale, invoice.balance) })}</span>}
                    </td>
                    <td>
                      <Chip tone={chip.tone} icon={chip.icon}>
                        {t(`status.${invoice.status}`)}
                      </Chip>
                    </td>
                    <td>
                      {payable && (
                        <Link href={checkoutPath(locale, invoice.id)} className={`text-label-m ${payStyles.actionLink}`}>
                          {t("invoices.pay")}
                          <span className="visually-hidden"> {invoice.number}</span>
                        </Link>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      {nextCursor !== null && (
        <Link href={`${filterHref(locale, filter)}${filter === "all" ? "?" : "&"}cursor=${encodeURIComponent(nextCursor)}`} className={`text-label-m ${orderStyles.titleLink}`}>
          {t("invoices.more")}
        </Link>
      )}
    </>
  );
}

/** One invoice: its lines, what was credited and paid, and how to pay what is left. */
export function InvoiceView({ locale, invoice, methods, dates }: { locale: Locale; invoice: CustomerInvoice; methods: readonly PaymentMethod[] | null; dates: DateDisplay }) {
  const t = createTranslator(locale, "websitePayments");
  const requests = createTranslator(locale, "websiteRequests");
  const account = createTranslator(locale, "websiteAccount");
  const chip = INVOICE_STATUS_CHIP[invoice.status];
  const payable = invoiceIsPayable(invoice.status) && !isZeroAmount(invoice.balance.amount);
  const rows = [
    { label: t("invoice.issued"), value: instantDateText(locale, invoice.issuedAt, dates.timeZone, dates.display) },
    ...(invoice.dueAt !== undefined ? [{ label: t("invoice.due"), value: instantDateText(locale, invoice.dueAt, dates.timeZone, dates.display) }] : []),
    { label: t("invoices.for"), value: invoiceFor(locale, invoice, dates) },
    {
      label: t("invoice.order"),
      value: (
        <Link href={`/${locale}/account/orders/${invoice.agreementId}`} className={orderStyles.titleLink}>
          {t("invoice.seeOrder")}
        </Link>
      ),
    },
  ];
  const totals = [
    { label: t("invoice.total"), value: formatMoney(locale, invoice.total) },
    ...(isZeroAmount(invoice.credited.amount) ? [] : [{ label: t("invoice.credited"), value: formatMoney(locale, invoice.credited) }]),
    { label: t("invoice.paid"), value: formatMoney(locale, invoice.paid) },
    { label: t("invoice.balance"), value: <strong>{formatMoney(locale, invoice.balance)}</strong> },
  ];
  return (
    <>
      <Breadcrumbs label={requests("breadcrumbs")} crumbs={[{ label: account("overview.title"), href: `/${locale}/account` }, { label: t("invoices.title"), href: invoicesPath(locale) }, { label: invoice.number }]} />
      <div className={styles.pageHeader}>
        <h1 className="text-title-l">{t("invoice.title", { number: invoice.number })}</h1>
        <Chip tone={chip.tone} icon={chip.icon}>
          {t(`status.${invoice.status}`)}
        </Chip>
      </div>
      {payable && (
        <section className={`${ui.card} ${styles.section}`} aria-labelledby="invoice-pay-title">
          <h2 id="invoice-pay-title" className="text-title-s">
            {t("invoice.toPay", { amount: formatMoney(locale, invoice.balance) })}
          </h2>
          {methods !== null && methods.length > 0 && (
            <div>
              <p className={`text-body-s ${styles.secondary}`}>{t("invoice.payWith")}</p>
              <ul className={`text-body-m ${payStyles.methodNames}`}>
                {methods.map((method) => (
                  <li key={method.code}>{methodName(locale, method)}</li>
                ))}
              </ul>
            </div>
          )}
          <div className={styles.actions}>
            <Link href={checkoutPath(locale, invoice.id)} className={buttonClass("primary")}>
              {t("invoice.pay")}
            </Link>
          </div>
        </section>
      )}
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="invoice-details-title">
        <h2 id="invoice-details-title" className="text-title-s">
          {t("invoice.details")}
        </h2>
        <DetailRows rows={rows} />
      </section>
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="invoice-lines-title">
        <h2 id="invoice-lines-title" className="text-title-s">
          {t("checkout.lines")}
        </h2>
        <table className={payStyles.lines}>
          <thead>
            <tr className="text-label-m">
              <th scope="col">{t("lines.item")}</th>
              <th scope="col" className={payStyles.number}>
                {t("lines.quantity")}
              </th>
              <th scope="col" className={payStyles.number}>
                {t("lines.unit")}
              </th>
              <th scope="col" className={payStyles.number}>
                {t("lines.amount")}
              </th>
            </tr>
          </thead>
          <tbody className="text-body-m">
            {invoice.lines.map((line) => (
              <tr key={line.lineNumber}>
                <td>{itemLabel(locale, line.item)}</td>
                <td className={payStyles.number}>{line.quantity}</td>
                <td className={payStyles.number}>{formatMoney(locale, line.unitAmount)}</td>
                <td className={payStyles.number}>{formatMoney(locale, line.amount)}</td>
              </tr>
            ))}
          </tbody>
        </table>
        <DetailRows rows={totals} />
      </section>
      {invoice.creditNotes.length > 0 && (
        <section className={`${ui.card} ${styles.section}`} aria-labelledby="invoice-credits-title">
          <h2 id="invoice-credits-title" className="text-title-s">
            {t("invoice.creditNotes")}
          </h2>
          <ul className={orderStyles.orderList}>
            {invoice.creditNotes.map((note) => (
              <li key={note.id} className={orderStyles.orderItem}>
                <div>
                  <p className="text-label-l">{note.number}</p>
                  <p className={`text-body-s ${styles.secondary}`}>
                    {t(`creditReason.${note.reason}`)} · {instantDateText(locale, note.issuedAt, dates.timeZone, dates.display)}
                  </p>
                </div>
                <span className="text-label-l">{formatMoney(locale, note.amount)}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
      <section className={`${ui.card} ${styles.section}`} aria-labelledby="invoice-receipts-title">
        <h2 id="invoice-receipts-title" className="text-title-s">
          {t("invoice.receipts")}
        </h2>
        {invoice.receipts.length === 0 ? (
          <p className="text-body-m">{t("invoice.noReceipts")}</p>
        ) : (
          <ul className={orderStyles.orderList}>
            {invoice.receipts.map((receipt) => {
              const receiptChip = RECEIPT_STATUS_CHIP[receipt.paymentStatus];
              return (
                <li key={receipt.id} className={orderStyles.orderItem}>
                  <div>
                    <Link href={receiptPath(locale, receipt.id)} className={`text-label-l ${orderStyles.titleLink}`}>
                      {receipt.number ?? receipt.reference}
                    </Link>
                    <p className={`text-body-s ${styles.secondary}`}>
                      {formatMoney(locale, receipt.amount)} · {instantDateText(locale, receipt.issuedAt, dates.timeZone, dates.display)}
                    </p>
                  </div>
                  <Chip tone={receiptChip.tone} icon={receiptChip.icon}>
                    {t(`receiptStatus.${receipt.paymentStatus}`)}
                  </Chip>
                </li>
              );
            })}
          </ul>
        )}
      </section>
    </>
  );
}

