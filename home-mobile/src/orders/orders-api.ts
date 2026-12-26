// The signed-in customer's orders and plans, visits, invoices and receipts (P1.M4):
// - scheduling.yaml: listMyAgreements, getMyAgreement;
// - fulfilment.yaml: listMyVisits, getMyVisit, getMyCheckInCode, getMyVisitCompletion,
//   confirmMyVisitCompletion, createMyVisitRating;
// - billing.yaml: listMyInvoices, getMyInvoice, listMyReceipts, getMyReceipt, and the public
//   listMarketPaymentMethods for the methods' names.
//
// BACKEND: every customer operation used here is `x-implementation: planned` (the files' headers).
// The app is built against the contract mock (`npm run contract:mock`) and the fake backend of
// the tests (src/test/fake-orders.ts). The payment methods and the catalogue are implemented.
//
// Personal data. Every answer here is the customer's own and is sent with `Cache-Control:
// no-store`. The app keeps none of it on the phone: screens hold it in memory while they are
// open (src/orders/live-resource.ts), and nothing is written to the offline cache. The check-in
// code is a secret (fulfilment.yaml CHECK-IN CODE): it is never logged, never put in a URL, an
// error message or the cache, and dropped when the screen goes away. Feedback is free text: never
// logged. Errors name the method and the path template only (src/api/client.ts).
import type { Schema } from '@home-service/api-client';

import type { AuthorizedApi } from '@/session/authorized-api';

import {
  checked,
  isAgreement,
  isAgreementSummary,
  isCheckInCode,
  isCompletion,
  isInvoice,
  isInvoiceSummary,
  isRating,
  isReceipt,
  isReceiptSummary,
  isVisit,
  isVisitSummary,
  pageOf,
} from './guards';

export type CustomerAgreementPage = Schema<'CustomerAgreementPage'>;
export type CustomerAgreementSummary = Schema<'CustomerAgreementSummary'>;
export type CustomerAgreement = Schema<'CustomerAgreement'>;
export type AgreementStatus = Schema<'SchedulingAgreementStatus'>;
export type AgreementKind = Schema<'SchedulingAgreementKind'>;
export type Schedule = Schema<'Schedule'>;
export type CustomerVisitPage = Schema<'CustomerVisitPage'>;
export type CustomerVisitSummary = Schema<'CustomerVisitSummary'>;
export type CustomerVisit = Schema<'CustomerVisit'>;
export type CustomerVisitProvider = Schema<'CustomerVisitProvider'>;
export type OccurrenceStatus = Schema<'OccurrenceStatus'>;
export type CustomerCheckInCode = Schema<'CustomerCheckInCode'>;
export type CustomerVisitCompletion = Schema<'CustomerVisitCompletion'>;
export type CustomerRatingInput = Schema<'CustomerRatingInput'>;
export type CustomerRating = Schema<'CustomerRating'>;
export type CustomerInvoicePage = Schema<'CustomerInvoicePage'>;
export type CustomerInvoiceSummary = Schema<'CustomerInvoiceSummary'>;
export type CustomerInvoice = Schema<'CustomerInvoice'>;
export type InvoiceStatus = Schema<'InvoiceStatus'>;
export type InvoiceItem = Schema<'InvoiceItem'>;
export type CreditNoteReason = Schema<'CreditNoteReason'>;
export type CustomerReceiptPage = Schema<'CustomerReceiptPage'>;
export type CustomerReceiptSummary = Schema<'CustomerReceiptSummary'>;
export type CustomerReceipt = Schema<'CustomerReceipt'>;
export type ReceiptPaymentStatus = Schema<'ReceiptPaymentStatus'>;
export type PaymentMethodList = Schema<'PaymentMethodList'>;
export type ServiceSummaryList = Schema<'ServiceSummaryList'>;
export type VisitPeriod = 'UPCOMING' | 'PAST';

/** Problem types these operations answer with (fulfilment.yaml FulfilmentConflict, FulfilmentInvalidInput). */
export const PROBLEMS = {
  stateConflict: 'urn:home-service:problem:fulfilment-state-conflict',
  concurrentChange: 'urn:home-service:problem:concurrent-change',
  inProgress: 'urn:home-service:problem:idempotency-request-in-progress',
  keyReused: 'urn:home-service:problem:idempotency-key-reused',
} as const;

/** A UUID, as the contract's path parameters require. Anything else is never put in a path. */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isId(value: unknown): value is string {
  return typeof value === 'string' && UUID.test(value);
}

/** A route parameter as an ID, or undefined (a deep link with something else in it). */
export function idParam(value: string | string[] | undefined): string | undefined {
  const single = Array.isArray(value) ? value[0] : value;
  return isId(single) ? single : undefined;
}

/** booking.yaml Cursor: at most 200 characters. A longer one is dropped rather than sent. */
function cursorQuery(cursor: string | undefined): Record<string, string> {
  return cursor !== undefined && cursor.length > 0 && cursor.length <= 200 ? { cursor } : {};
}

export function listMyAgreements(api: AuthorizedApi, options: { readonly cursor?: string; readonly signal?: AbortSignal } = {}): Promise<CustomerAgreementPage> {
  return checked(api.request('GET', '/api/v1/agreements', { query: cursorQuery(options.cursor), signal: options.signal }), pageOf(isAgreementSummary), 'listMyAgreements');
}

export function getMyAgreement(api: AuthorizedApi, agreementId: string, signal?: AbortSignal): Promise<CustomerAgreement> {
  return checked(api.request('GET', '/api/v1/agreements/{agreementId}', { pathParams: { agreementId }, signal }), isAgreement, 'getMyAgreement');
}

export function listMyVisits(
  api: AuthorizedApi,
  options: { readonly period: VisitPeriod; readonly agreementId?: string; readonly cursor?: string; readonly signal?: AbortSignal },
): Promise<CustomerVisitPage> {
  const query: Record<string, string> = { period: options.period, ...cursorQuery(options.cursor) };
  if (options.agreementId !== undefined) {
    query.agreementId = options.agreementId;
  }
  return checked(api.request('GET', '/api/v1/visits', { query, signal: options.signal }), pageOf(isVisitSummary), 'listMyVisits');
}

export function getMyVisit(api: AuthorizedApi, occurrenceId: string, signal?: AbortSignal): Promise<CustomerVisit> {
  return checked(api.request('GET', '/api/v1/visits/{occurrenceId}', { pathParams: { occurrenceId }, signal }), isVisit, 'getMyVisit');
}

/** The check-in code: a secret. The caller keeps it in memory only. */
export function getMyCheckInCode(api: AuthorizedApi, occurrenceId: string, signal?: AbortSignal): Promise<CustomerCheckInCode> {
  return checked(api.request('GET', '/api/v1/visits/{occurrenceId}/check-in-code', { pathParams: { occurrenceId }, signal }), isCheckInCode, 'getMyCheckInCode');
}

export function getMyVisitCompletion(api: AuthorizedApi, occurrenceId: string, signal?: AbortSignal): Promise<CustomerVisitCompletion> {
  return checked(api.request('GET', '/api/v1/visits/{occurrenceId}/completion', { pathParams: { occurrenceId }, signal }), isCompletion, 'getMyVisitCompletion');
}

/**
 * Confirms a completed visit. No Idempotency-Key in the contract: confirming again "returns the
 * visit unchanged", so the customer can safely tap again after a lost answer. Sent once.
 */
export function confirmMyVisitCompletion(api: AuthorizedApi, occurrenceId: string): Promise<CustomerVisit> {
  return checked(api.request('POST', '/api/v1/visits/{occurrenceId}/completion-confirmation', { pathParams: { occurrenceId } }), isVisit, 'confirmMyVisitCompletion');
}

/** Rates a visit. The key makes a retry safe: the server answers it with the first answer. */
export function createMyVisitRating(api: AuthorizedApi, occurrenceId: string, input: CustomerRatingInput, idempotencyKey: string): Promise<CustomerRating> {
  return checked(api.request('POST', '/api/v1/visits/{occurrenceId}/rating', { pathParams: { occurrenceId }, body: input, idempotencyKey }), isRating, 'createMyVisitRating');
}

export function listMyInvoices(api: AuthorizedApi, options: { readonly agreementId?: string; readonly cursor?: string; readonly signal?: AbortSignal } = {}): Promise<CustomerInvoicePage> {
  const query: Record<string, string> = cursorQuery(options.cursor);
  if (options.agreementId !== undefined) {
    query.agreementId = options.agreementId;
  }
  return checked(api.request('GET', '/api/v1/invoices', { query, signal: options.signal }), pageOf(isInvoiceSummary), 'listMyInvoices');
}

export function getMyInvoice(api: AuthorizedApi, invoiceId: string, signal?: AbortSignal): Promise<CustomerInvoice> {
  return checked(api.request('GET', '/api/v1/invoices/{invoiceId}', { pathParams: { invoiceId }, signal }), isInvoice, 'getMyInvoice');
}

export function listMyReceipts(api: AuthorizedApi, options: { readonly cursor?: string; readonly signal?: AbortSignal } = {}): Promise<CustomerReceiptPage> {
  return checked(api.request('GET', '/api/v1/receipts', { query: cursorQuery(options.cursor), signal: options.signal }), pageOf(isReceiptSummary), 'listMyReceipts');
}

export function getMyReceipt(api: AuthorizedApi, receiptId: string, signal?: AbortSignal): Promise<CustomerReceipt> {
  return checked(api.request('GET', '/api/v1/receipts/{receiptId}', { pathParams: { receiptId }, signal }), isReceipt, 'getMyReceipt');
}
