// Paying an invoice in the app (P1.M3), billing.yaml's customer checkout operations, all
// implemented (D1):
// - getMyInvoiceCheckout: what can be paid now, how, and the attempts so far;
// - startMyPaymentAttempt: starts a payment, with an Idempotency-Key;
// - getMyPaymentAttempt: one attempt, read while it is not final (STATUS POLLING);
// - recordMyPaymentAttemptReturn: the customer came back from the gateway's hosted page (no body,
//   changes no status, asks the server to verify).
//
// Personal data and credentials. Every answer is sent with `Cache-Control: no-store` and is kept
// in memory only, by the screen that shows it: nothing here is written to the offline cache. The
// phone number of a mobile-money payment goes to the server in the request body only, never in a
// URL, a log or an error message. The gateway's `checkoutUrl` is a credential for one payment: it
// is opened in the in-app browser (browser.ts) and never logged or stored. Errors name the method
// and the path template only (src/api/client.ts).
import type { Schema } from '@home-service/api-client';

import { ApiError } from '@/api/client';
import type { AuthorizedApi } from '@/session/authorized-api';

export type Checkout = Schema<'Checkout'>;
export type CheckoutState = Schema<'CheckoutState'>;
export type NotPayableReason = Schema<'NotPayableReason'>;
export type CustomerPaymentAttempt = Schema<'CustomerPaymentAttempt'>;
export type CustomerPaymentAttemptInput = Schema<'CustomerPaymentAttemptInput'>;
export type PaymentAttemptProgress = Schema<'PaymentAttemptProgress'>;
export type PaymentStatus = Schema<'PaymentStatus'>;
export type PaymentMethod = Schema<'PaymentMethod'>;
export type PaymentMethodGroup = Schema<'PaymentMethodGroup'>;
export type PaymentAttemptChannel = Schema<'PaymentAttemptChannel'>;
export type MoneyAmount = Schema<'MoneyAmount'>;
export type InvoiceStatus = Schema<'InvoiceStatus'>;

/** One earlier attempt a 409 earlier-payment-awaiting names (billing.yaml EarlierPaymentAwaitingProblem). */
export interface EarlierAttempt {
  readonly method: string;
  readonly channel: PaymentAttemptChannel;
}

/** One input error of a 422 (shared.yaml InvalidInputProblem). */
export interface InputError {
  readonly code: string;
  readonly pointer?: string;
}

/** The problem types the checkout operations answer with (billing.yaml, file header "RETRY"). */
export const PAYMENT_PROBLEMS = {
  stateConflict: 'urn:home-service:problem:payment-state-conflict',
  inProgress: 'urn:home-service:problem:payment-in-progress',
  earlierAwaiting: 'urn:home-service:problem:earlier-payment-awaiting',
  amountChanged: 'urn:home-service:problem:payment-amount-changed',
  attemptsExhausted: 'urn:home-service:problem:payment-attempts-exhausted',
  gatewayUnavailable: 'urn:home-service:problem:payment-gateway-unavailable',
  requestInProgress: 'urn:home-service:problem:idempotency-request-in-progress',
  keyReused: 'urn:home-service:problem:idempotency-key-reused',
  concurrentChange: 'urn:home-service:problem:concurrent-change',
} as const;

type Fields = Record<string, unknown>;

const isObject = (value: unknown): value is Fields => typeof value === 'object' && value !== null && !Array.isArray(value);
const isString = (value: unknown): value is string => typeof value === 'string';
const isOptionalString = (value: unknown) => value === undefined || isString(value);
const isIn = (values: readonly string[]) => (value: unknown) => isString(value) && values.includes(value);
const isOptionalIn = (values: readonly string[]) => (value: unknown) => value === undefined || isIn(values)(value);

// The enums of billing.yaml, as this version shows them. An answer with another value is an
// `invalid-response`: the app never guesses what a status it does not know means for a payment.
const PAYMENT_STATUSES = [
  'CREATED',
  'AWAITING_CUSTOMER_ACTION',
  'PROCESSING',
  'VERIFICATION_PENDING',
  'SUCCEEDED',
  'FAILED',
  'EXPIRED',
  'CANCELLED',
  'DUPLICATE',
  'PARTIALLY_REFUNDED',
  'REFUNDED',
  'DISPUTED',
  'CHARGED_BACK',
];
const CHECKOUT_STATES = ['PAYABLE', 'IN_PROGRESS', 'PAID', 'NOT_PAYABLE'];
const NOT_PAYABLE_REASONS = ['NOTHING_OWED', 'INVOICE_CLOSED', 'ATTEMPTS_EXHAUSTED', 'NO_METHOD_AVAILABLE', 'IN_COMBINED_PAYMENT'];
const CUSTOMER_ACTIONS = ['REDIRECT', 'APPROVE_ON_PHONE'];
const GROUPS = ['MOBILE_MONEY', 'BANK_WALLET', 'CARD', 'BANK_TRANSFER'];
const FAILURE_REASONS = ['DECLINED', 'INSUFFICIENT_FUNDS', 'GATEWAY_ERROR', 'OTHER'];
const INVOICE_STATUSES = ['DRAFT', 'ISSUED', 'DUE', 'OVERDUE', 'PARTLY_PAID', 'PAID', 'VOID', 'WRITTEN_OFF'];

/** shared.yaml MoneyAmount: shown as sent, so both parts must be strings. */
function isMoney(value: unknown): value is MoneyAmount {
  return isObject(value) && isString(value.amount) && isString(value.currency);
}

const isOptionalMoney = (value: unknown) => value === undefined || isMoney(value);
const isOptionalPoll = (value: unknown) => value === undefined || (typeof value === 'number' && Number.isFinite(value));

function isMethod(value: unknown): value is PaymentMethod {
  return (
    isObject(value) &&
    isString(value.code) &&
    isIn(GROUPS)(value.group) &&
    Array.isArray(value.names) &&
    value.names.every((name) => isObject(name) && isString(name.language) && isString(name.name)) &&
    isIn(CUSTOMER_ACTIONS)(value.customerAction) &&
    typeof value.requiresPhoneNumber === 'boolean'
  );
}

export function isAttempt(value: unknown): value is CustomerPaymentAttempt {
  return (
    isObject(value) &&
    isString(value.id) &&
    isIn(PAYMENT_STATUSES)(value.status) &&
    isString(value.method) &&
    isIn(CUSTOMER_ACTIONS)(value.customerAction) &&
    isMoney(value.amount) &&
    isOptionalString(value.checkoutUrl) &&
    isOptionalString(value.phoneNumberMasked) &&
    isOptionalString(value.customerActionExpiresAt) &&
    isOptionalIn(FAILURE_REASONS)(value.failureReason) &&
    isString(value.createdAt) &&
    isOptionalString(value.confirmedAt)
  );
}

export function isCheckout(value: unknown): value is Checkout {
  if (!isObject(value) || !isObject(value.invoice)) {
    return false;
  }
  const invoice = value.invoice;
  return (
    isString(value.marketCode) &&
    isString(invoice.id) &&
    isOptionalString(invoice.number) &&
    isIn(INVOICE_STATUSES)(invoice.status) &&
    isMoney(invoice.total) &&
    isMoney(invoice.balance) &&
    isOptionalString(invoice.dueAt) &&
    isIn(CHECKOUT_STATES)(value.state) &&
    isOptionalIn(NOT_PAYABLE_REASONS)(value.notPayableReason) &&
    isOptionalMoney(value.amountToPay) &&
    Array.isArray(value.attempts) &&
    value.attempts.every(isAttempt) &&
    Array.isArray(value.methods) &&
    value.methods.every(isMethod) &&
    isOptionalPoll(value.pollAfterSeconds) &&
    // Paying needs the amount the server asks for: a PAYABLE checkout without one cannot be paid.
    (value.state !== 'PAYABLE' || isMoney(value.amountToPay))
  );
}

export function isProgress(value: unknown): value is PaymentAttemptProgress {
  return isObject(value) && isAttempt(value.attempt) && isIn(CHECKOUT_STATES)(value.checkoutState) && isOptionalPoll(value.pollAfterSeconds);
}

/** The answer, when it has the shape the screens need; otherwise an `invalid-response` error. */
async function checked<T>(request: Promise<unknown>, guard: (value: unknown) => value is T, operation: string): Promise<T> {
  const body = await request;
  if (!guard(body)) {
    throw new ApiError('invalid-response', `${operation} returned an answer this version cannot show`);
  }
  return body;
}

export function getMyInvoiceCheckout(api: AuthorizedApi, invoiceId: string, signal?: AbortSignal): Promise<Checkout> {
  return checked(api.request('GET', '/api/v1/invoices/{invoiceId}/checkout', { pathParams: { invoiceId }, signal }), isCheckout, 'getMyInvoiceCheckout');
}

/**
 * Starts a payment. The key makes a resend safe: the server answers the same key and body with the
 * attempt it created, never a second one (billing.yaml "RETRY"). The body may hold the phone number:
 * never logged.
 */
export function startMyPaymentAttempt(api: AuthorizedApi, invoiceId: string, input: CustomerPaymentAttemptInput, idempotencyKey: string): Promise<PaymentAttemptProgress> {
  return checked(
    api.request('POST', '/api/v1/invoices/{invoiceId}/payment-attempts', { pathParams: { invoiceId }, body: input, idempotencyKey }),
    isProgress,
    'startMyPaymentAttempt',
  );
}

export function getMyPaymentAttempt(api: AuthorizedApi, attemptId: string, signal?: AbortSignal): Promise<PaymentAttemptProgress> {
  return checked(api.request('GET', '/api/v1/payment-attempts/{attemptId}', { pathParams: { attemptId }, signal }), isProgress, 'getMyPaymentAttempt');
}

/**
 * The customer is back from the gateway's hosted page. Idempotent and without a body, so the
 * client may send it again (it has no Idempotency-Key in the contract, so it is sent once per call).
 */
export function recordMyPaymentAttemptReturn(api: AuthorizedApi, attemptId: string, signal?: AbortSignal): Promise<PaymentAttemptProgress> {
  return checked(api.request('POST', '/api/v1/payment-attempts/{attemptId}/return', { pathParams: { attemptId }, signal }), isProgress, 'recordMyPaymentAttemptReturn');
}
