// What the order, visit and payment screens show and allow, from the contracts (scheduling.yaml,
// fulfilment.yaml, billing.yaml), as the website's features/orders/model.ts. Pure functions of
// the API's records: the backend decides, and answers 409 when the state changed meanwhile.
import { ApiError } from '@/api/client';
import { outcomeUnknown } from '@/api/idempotency';
import { NotSignedInError } from '@/session/access-tokens';
import type { IconName } from '@/ui/icon';

import {
  PROBLEMS,
  type AgreementStatus,
  type CustomerVisit,
  type InvoiceStatus,
  type OccurrenceStatus,
  type ReceiptPaymentStatus,
} from './orders-api';

/** Status chip tones (Figma "Status chip" 12:188). */
export type ChipTone = 'neutral' | 'brand' | 'success' | 'warning' | 'danger' | 'info';

export interface ChipStyle {
  readonly tone: ChipTone;
  readonly icon?: IconName;
}

/**
 * Figma "Bookings / Scheduled visits" (28:2332): a provider being found is info ("Arranging"),
 * a confirmed provider success (labelled "Scheduled", as the website does); the visit-day states
 * follow the tone mapping of the Status chip component (Info = in progress, Danger = missed).
 */
export const OCCURRENCE_CHIP: Readonly<Record<OccurrenceStatus, ChipStyle>> = {
  SCHEDULED: { tone: 'info', icon: 'clockSmall' },
  PROVIDER_CONFIRMED: { tone: 'success', icon: 'check' },
  EN_ROUTE: { tone: 'info', icon: 'clockSmall' },
  ARRIVED: { tone: 'brand', icon: 'check' },
  IN_PROGRESS: { tone: 'info', icon: 'clockSmall' },
  COMPLETED: { tone: 'success', icon: 'check' },
  MISSED: { tone: 'danger' },
  NO_ACCESS: { tone: 'danger' },
  SKIPPED: { tone: 'neutral' },
  RESCHEDULED: { tone: 'neutral' },
  CANCELLED: { tone: 'neutral' },
};

export const AGREEMENT_CHIP: Readonly<Record<AgreementStatus, ChipStyle>> = {
  AWAITING_PAYMENT: { tone: 'warning', icon: 'clockSmall' },
  ACTIVE: { tone: 'success', icon: 'check' },
  TRIAL: { tone: 'info', icon: 'clockSmall' },
  PAUSED: { tone: 'neutral' },
  NOTICE_PERIOD: { tone: 'warning' },
  COMPLETED: { tone: 'success', icon: 'check' },
  CANCELLED: { tone: 'neutral' },
};

/** Figma "Payments / Invoices" (32:3852): Due is warning, Paid success. */
export const INVOICE_CHIP: Readonly<Record<InvoiceStatus, ChipStyle>> = {
  DRAFT: { tone: 'neutral' },
  ISSUED: { tone: 'neutral', icon: 'clockSmall' },
  DUE: { tone: 'warning', icon: 'clockSmall' },
  OVERDUE: { tone: 'danger' },
  PARTLY_PAID: { tone: 'warning', icon: 'clockSmall' },
  PAID: { tone: 'success', icon: 'check' },
  VOID: { tone: 'neutral' },
  WRITTEN_OFF: { tone: 'neutral' },
};

export const RECEIPT_CHIP: Readonly<Record<ReceiptPaymentStatus, ChipStyle>> = {
  SUCCEEDED: { tone: 'success', icon: 'check' },
  PARTIALLY_REFUNDED: { tone: 'info' },
  REFUNDED: { tone: 'info' },
  DISPUTED: { tone: 'warning' },
  CHARGED_BACK: { tone: 'danger' },
};

/** The statuses that are not final: the visit can still change on its own, so the screen refreshes. */
export function isLive(status: OccurrenceStatus): boolean {
  return status === 'SCHEDULED' || status === 'PROVIDER_CONFIRMED' || status === 'EN_ROUTE' || status === 'ARRIVED' || status === 'IN_PROGRESS';
}

/** fulfilment.yaml getMyCheckInCode: a code exists only while the provider is confirmed or on the way. */
export function hasCheckInCode(status: OccurrenceStatus): boolean {
  return status === 'PROVIDER_CONFIRMED' || status === 'EN_ROUTE';
}

/** fulfilment.yaml confirmMyVisitCompletion: a COMPLETED visit the customer has not confirmed yet. */
export function canConfirmCompletion(visit: Pick<CustomerVisit, 'occurrenceStatus' | 'completionConfirmedAt'>): boolean {
  return visit.occurrenceStatus === 'COMPLETED' && visit.completionConfirmedAt === undefined;
}

export type StepKey = 'confirmed' | 'onTheWay' | 'arrived' | 'started' | 'completed';
export type StepState = 'done' | 'current' | 'upcoming';

const STEPS: readonly StepKey[] = ['confirmed', 'onTheWay', 'arrived', 'started', 'completed'];

const REACHED: Partial<Record<OccurrenceStatus, number>> = {
  SCHEDULED: -1,
  PROVIDER_CONFIRMED: 0,
  EN_ROUTE: 1,
  ARRIVED: 2,
  IN_PROGRESS: 3,
  COMPLETED: 4,
};

/**
 * The visit-day steps (Figma "14 Visit day"): provider confirmed, on the way, arrived, started,
 * completed. Null for a visit that will not happen as planned (missed, no access, skipped,
 * rescheduled, cancelled), which shows its status instead.
 */
export function visitSteps(status: OccurrenceStatus): readonly { readonly key: StepKey; readonly state: StepState }[] | null {
  const reached = REACHED[status];
  if (reached === undefined) {
    return null;
  }
  return STEPS.map((key, index) => ({ key, state: index <= reached ? 'done' : index === reached + 1 ? 'current' : 'upcoming' }));
}

/** A four-digit code as its digits, one per box; anything else as one box. */
export function codeDigits(code: string): readonly string[] {
  return /^[0-9]{4}$/.test(code) ? code.split('') : [code];
}

/**
 * Why an action did not go through, as the screen says it (the website's bookingErrorOf, with
 * fulfilment's problems). fulfilment.yaml documents no 503, so EVERY 5xx is an unknown outcome:
 * the action may or may not have been done, and the app never says that nothing changed.
 */
export type ActionProblem =
  /** No answer, a timeout, an unreadable answer, a 5xx, or 409 idempotency-request-in-progress. */
  | 'unknownOutcome'
  /** 409 fulfilment-state-conflict: the visit's state does not allow it (already rated, not completed, past the window). */
  | 'stateChanged'
  /** 409 concurrent-change: changed at the same moment; reloading shows the new state. */
  | 'concurrentChange'
  /** 403: only the person who received the service can do this (a gift's payer, Design §6.9). */
  | 'recipientOnly'
  | 'notFound'
  /** 422 with field errors, or without (the answers are not acceptable). */
  | 'invalid'
  /** 422 idempotency-key-reused: the screen is out of date; reload it. */
  | 'keyReused'
  | 'tooManyRequests'
  | 'sessionEnded'
  | 'generic';

export function actionProblemOf(error: unknown): ActionProblem {
  if (error instanceof NotSignedInError) {
    return 'sessionEnded';
  }
  if (outcomeUnknown(error)) {
    return 'unknownOutcome';
  }
  if (!(error instanceof ApiError) || error.kind !== 'http') {
    return 'generic';
  }
  switch (error.status) {
    case 401:
      return 'sessionEnded';
    case 403:
      return 'recipientOnly';
    case 404:
      return 'notFound';
    case 409:
      return error.problemType === PROBLEMS.concurrentChange ? 'concurrentChange' : 'stateChanged';
    case 422:
      return error.problemType === PROBLEMS.keyReused ? 'keyReused' : 'invalid';
    case 429:
      return 'tooManyRequests';
    default:
      return 'generic';
  }
}
