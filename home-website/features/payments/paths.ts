import type { Locale } from "@home-service/i18n/website";

/*
 * The signed-in pay flow's pages (P1.W1c). None carries a secret: the IDs are the customer's own
 * records, and the gateway's checkout URL or a phone number never goes into one.
 */

export function invoicesPath(locale: Locale): string {
  return `/${locale}/account/invoices`;
}

export function invoicePath(locale: Locale, invoiceId: string): string {
  return `/${locale}/account/invoices/${invoiceId}`;
}

/** The checkout of an invoice, optionally with a method chosen ("I didn't get the prompt"). */
export function checkoutPath(locale: Locale, invoiceId: string, method?: string): string {
  return `/${locale}/account/invoices/${invoiceId}/pay${method === undefined ? "" : `?method=${encodeURIComponent(method)}`}`;
}

/** The waiting screen of an attempt of the invoice. */
export function attemptPath(locale: Locale, invoiceId: string, attemptId: string): string {
  return `/${locale}/account/invoices/${invoiceId}/payments/${attemptId}`;
}

export function receiptsPath(locale: Locale): string {
  return `/${locale}/account/receipts`;
}

export function receiptPath(locale: Locale, receiptId: string): string {
  return `/${locale}/account/receipts/${receiptId}`;
}
