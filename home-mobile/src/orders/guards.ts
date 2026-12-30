// Checks of the answers the screens read, so an answer the app cannot show (a missing field, a
// status this version does not know) is an `invalid-response` error, never a crash or a wrong
// screen. Only what the screens use is checked; the generated types describe the rest.
import { ApiError } from '@/api/client';

import type {
  CustomerAgreement,
  CustomerAgreementSummary,
  CustomerCheckInCode,
  CustomerInvoice,
  CustomerInvoiceSummary,
  CustomerRating,
  CustomerReceipt,
  CustomerReceiptSummary,
  CustomerVisit,
  CustomerVisitCompletion,
  CustomerVisitSummary,
} from './orders-api';

type Guard<T> = (value: unknown) => value is T;
type Fields = Record<string, unknown>;

const isObject = (value: unknown): value is Fields => typeof value === 'object' && value !== null && !Array.isArray(value);
const isString = (value: unknown): value is string => typeof value === 'string';
const isOptionalString = (value: unknown) => value === undefined || isString(value);
const isIn = (values: readonly string[]) => (value: unknown) => isString(value) && values.includes(value);

// The enums of the contracts (scheduling.yaml, fulfilment.yaml, billing.yaml), as this version shows them.
const KINDS = ['ONE_TIME_ORDER', 'RECURRING_PLAN', 'PLACEMENT'];
const AGREEMENT_STATUSES = ['AWAITING_PAYMENT', 'ACTIVE', 'TRIAL', 'PAUSED', 'NOTICE_PERIOD', 'COMPLETED', 'CANCELLED'];
const OCCURRENCE_STATUSES = ['SCHEDULED', 'PROVIDER_CONFIRMED', 'EN_ROUTE', 'ARRIVED', 'IN_PROGRESS', 'COMPLETED', 'MISSED', 'NO_ACCESS', 'SKIPPED', 'RESCHEDULED', 'CANCELLED'];
const INVOICE_STATUSES = ['DRAFT', 'ISSUED', 'DUE', 'OVERDUE', 'PARTLY_PAID', 'PAID', 'VOID', 'WRITTEN_OFF'];
const RECEIPT_STATUSES = ['SUCCEEDED', 'PARTIALLY_REFUNDED', 'REFUNDED', 'DISPUTED', 'CHARGED_BACK'];

/** shared.yaml MoneyAmount: shown as sent, so both parts must be strings. */
function isMoney(value: unknown): boolean {
  return isObject(value) && isString(value.amount) && isString(value.currency);
}

const isOptionalMoney = (value: unknown) => value === undefined || isMoney(value);

function isProvider(value: unknown): boolean {
  return isObject(value) && isString(value.firstName) && (value.role === 'LEAD' || value.role === 'HELPER') && isOptionalString(value.photoUrl);
}

function isSchedule(value: unknown): boolean {
  if (!isObject(value) || !isString(value.startTime) || typeof value.durationMinutes !== 'number') {
    return false;
  }
  if (value.type === 'ONE_TIME') {
    return isString(value.date);
  }
  return value.type === 'WEEKLY' && isString(value.startsOn) && Array.isArray(value.days) && typeof value.intervalWeeks === 'number';
}

export const isAgreementSummary: Guard<CustomerAgreementSummary> = (value): value is CustomerAgreementSummary =>
  isObject(value) &&
  isString(value.id) &&
  isString(value.reference) &&
  isIn(KINDS)(value.kind) &&
  isIn(AGREEMENT_STATUSES)(value.status) &&
  isString(value.serviceCode) &&
  (value.nextOccurrence === undefined || (isObject(value.nextOccurrence) && isString(value.nextOccurrence.startsAt)));

export const isAgreement: Guard<CustomerAgreement> = (value): value is CustomerAgreement =>
  isAgreementSummary(value) &&
  isString((value as Fields).timeZone) &&
  isSchedule((value as Fields).schedule) &&
  isOptionalMoney((value as Fields).agreedPrice) &&
  ((value as Fields).serviceLocation === undefined || (isObject((value as Fields).serviceLocation) && isObject(((value as Fields).serviceLocation as Fields).values)));

export const isVisitSummary: Guard<CustomerVisitSummary> = (value): value is CustomerVisitSummary =>
  isObject(value) &&
  isString(value.occurrenceId) &&
  isIn(OCCURRENCE_STATUSES)(value.occurrenceStatus) &&
  isString(value.startsAt) &&
  isString(value.endsAt) &&
  isString(value.timeZone) &&
  Array.isArray(value.providers) &&
  value.providers.every(isProvider);

export const isVisit: Guard<CustomerVisit> = (value): value is CustomerVisit =>
  isVisitSummary(value) &&
  isObject((value as Fields).rating) &&
  typeof ((value as Fields).rating as Fields).rated === 'boolean' &&
  typeof ((value as Fields).rating as Fields).canRate === 'boolean' &&
  isOptionalString((value as Fields).agreementId) &&
  isOptionalString((value as Fields).completionConfirmedAt);

export const isCheckInCode: Guard<CustomerCheckInCode> = (value): value is CustomerCheckInCode =>
  isObject(value) && isString(value.code) && isString(value.qrValue) && isString(value.validUntil) && isOptionalString(value.lockedUntil);

export const isCompletion: Guard<CustomerVisitCompletion> = (value): value is CustomerVisitCompletion =>
  isObject(value) && Array.isArray(value.photos) && value.photos.every((photo) => isObject(photo) && isString(photo.id) && isString(photo.url)) && isOptionalString(value.noteForCustomer);

export const isRating: Guard<CustomerRating> = (value): value is CustomerRating => isObject(value) && isString(value.id);

export const isReceiptSummary: Guard<CustomerReceiptSummary> = (value): value is CustomerReceiptSummary =>
  isObject(value) &&
  isString(value.id) &&
  isString(value.reference) &&
  isString(value.issuedAt) &&
  isMoney(value.amount) &&
  isString(value.method) &&
  isIn(RECEIPT_STATUSES)(value.paymentStatus) &&
  isOptionalString(value.number);

function isSeller(value: unknown): boolean {
  return value === undefined || (isObject(value) && isString(value.legalName) && isString(value.taxRegistrationNumber) && isOptionalString(value.address));
}

function isTaxLines(value: unknown): boolean {
  return (
    value === undefined ||
    (Array.isArray(value) &&
      value.every((line) => isObject(line) && isString(line.taxCode) && isString(line.ratePercent) && isMoney(line.taxableAmount) && isMoney(line.amount)))
  );
}

export const isReceipt: Guard<CustomerReceipt> = (value): value is CustomerReceipt =>
  isReceiptSummary(value) &&
  isSeller((value as Fields).seller) &&
  isTaxLines((value as Fields).taxLines) &&
  isString((value as Fields).confirmedAt) &&
  Array.isArray((value as Fields).allocations) &&
  ((value as Fields).allocations as unknown[]).every((item) => isObject(item) && isString(item.invoiceId) && isString(item.invoiceNumber) && isMoney(item.amount));

export const isInvoiceSummary: Guard<CustomerInvoiceSummary> = (value): value is CustomerInvoiceSummary =>
  isObject(value) &&
  isString(value.id) &&
  isString(value.number) &&
  isString(value.agreementId) &&
  (value.kind === 'PERIOD' || value.kind === 'ADDITIONAL') &&
  isIn(INVOICE_STATUSES)(value.status) &&
  isString(value.issuedAt) &&
  [value.total, value.credited, value.paid, value.balance].every(isMoney);

export const isInvoice: Guard<CustomerInvoice> = (value): value is CustomerInvoice =>
  isInvoiceSummary(value) &&
  Array.isArray((value as Fields).lines) &&
  ((value as Fields).lines as unknown[]).every(
    (line) => isObject(line) && typeof line.lineNumber === 'number' && isString(line.item) && typeof line.quantity === 'number' && isMoney(line.unitAmount) && isMoney(line.amount),
  ) &&
  Array.isArray((value as Fields).creditNotes) &&
  ((value as Fields).creditNotes as unknown[]).every((note) => isObject(note) && isString(note.id) && isString(note.number) && isString(note.reason) && isMoney(note.amount)) &&
  Array.isArray((value as Fields).receipts) &&
  ((value as Fields).receipts as unknown[]).every(isReceiptSummary);

/** A page whose every item passes the item's check. */
export function pageOf<T>(item: Guard<T>): Guard<{ items: T[]; nextCursor?: string }> {
  return (value): value is { items: T[]; nextCursor?: string } => isObject(value) && Array.isArray(value.items) && value.items.every(item) && isOptionalString(value.nextCursor);
}

/** The answer when it passes the check; otherwise an `invalid-response` error naming the operation only. */
export async function checked<T>(answer: Promise<unknown>, guard: Guard<T>, operation: string): Promise<T> {
  const value = await answer;
  if (!guard(value)) {
    throw new ApiError('invalid-response', `${operation} returned an answer the app cannot show`);
  }
  return value;
}
