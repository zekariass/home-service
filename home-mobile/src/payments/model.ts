// The pay flow's rules as the app's screens need them (billing.yaml "CHECKOUT STATE", "THE
// PAYMENT STATUS", "RETRY", "STATUS POLLING"; Design §10.5), as the website's
// home-website/features/payments/model.ts (P1.W1c, P1.D3), adapted to the app's ApiError. Pure
// functions, tested without a server. Nothing here calculates an amount: every amount is the
// API's MoneyAmount, shown as it came (src/format/money.ts).
import type { Locale } from '@home-service/i18n/mobile';

import { ApiError } from '@/api/client';
import type { ChipTone } from '@/orders/model';
import { NotSignedInError } from '@/session/access-tokens';
import type { IconName } from '@/ui/icon';

import {
  PAYMENT_PROBLEMS,
  type Checkout,
  type CustomerPaymentAttempt,
  type CustomerPaymentAttemptInput,
  type EarlierAttempt,
  type InputError,
  type InvoiceStatus,
  type MoneyAmount,
  type PaymentAttemptProgress,
  type PaymentMethod,
  type PaymentMethodGroup,
  type PaymentStatus,
} from './payments-api';

/** Design §10.5: methods grouped Mobile money, Bank wallets, Cards, Bank transfer, in this order. */
export const METHOD_GROUP_ORDER: readonly PaymentMethodGroup[] = ['MOBILE_MONEY', 'BANK_WALLET', 'CARD', 'BANK_TRANSFER'];

/** The statuses of an attempt that is not final (billing.yaml PaymentStatus): the waiting screens. */
const NOT_FINAL: readonly PaymentStatus[] = ['CREATED', 'AWAITING_CUSTOMER_ACTION', 'PROCESSING', 'VERIFICATION_PENDING'];

export function isFinal(status: PaymentStatus): boolean {
  return !NOT_FINAL.includes(status);
}

/** The method's name in the app's language, else English, else the first the market has, else its code. */
export function methodName(locale: Locale, method: Pick<PaymentMethod, 'code' | 'names'>): string {
  return method.names.find((name) => name.language === locale)?.name ?? method.names.find((name) => name.language === 'en')?.name ?? method.names[0]?.name ?? method.code;
}

/** The name of a method known only by its code (an attempt), from the checkout's methods. */
export function methodNameOf(locale: Locale, code: string, methods: readonly PaymentMethod[]): string {
  const method = methods.find((candidate) => candidate.code === code);
  return method === undefined ? code : methodName(locale, method);
}

/**
 * The letters in a method's logo slot (Figma "Payment method row" 15:629). The contract's `iconUrl`
 * is an image on another host, which the checkout never loads (no third-party image on a payment
 * screen, and no request that tells another host who is paying).
 * OPEN-QUESTION (method logos; P1.M3 pull request, as the website's P1.W1c): billing serves the
 * logos from our own origin, or the apps ship them. Until then the initials stand in.
 */
export function methodInitials(name: string): string {
  const words = name
    .replace(/\(.*?\)/g, '')
    .split(/\s+/)
    .filter((word) => word !== '');
  const letters = words.length > 1 ? words.slice(0, 2).map((word) => Array.from(word)[0] ?? '') : Array.from(words[0] ?? '').slice(0, 2);
  return letters.join('').toUpperCase();
}

/** The checkout's methods by group, in the design's group order and the API's order within a group. */
export function groupMethods(methods: readonly PaymentMethod[]): { readonly group: PaymentMethodGroup; readonly methods: readonly PaymentMethod[] }[] {
  return METHOD_GROUP_ORDER.flatMap((group) => {
    const inGroup = methods.filter((method) => method.group === group);
    return inGroup.length > 0 ? [{ group, methods: inGroup }] : [];
  });
}

/** The newest attempt that is not final: the one an IN_PROGRESS checkout waits for (attempts are newest first). */
export function pendingAttempt(checkout: Pick<Checkout, 'attempts'>): CustomerPaymentAttempt | null {
  return checkout.attempts.find((attempt) => !isFinal(attempt.status)) ?? null;
}

/** The latest attempt when it did not work (FAILED, EXPIRED, CANCELLED): a PAYABLE checkout says why. */
export function lastUnsuccessfulAttempt(checkout: Pick<Checkout, 'attempts'>): CustomerPaymentAttempt | null {
  const latest = checkout.attempts[0];
  return latest !== undefined && (latest.status === 'FAILED' || latest.status === 'EXPIRED' || latest.status === 'CANCELLED') ? latest : null;
}

/** A decimal string that is zero ("0", "0.00"): no arithmetic, only the string's digits. */
export function isZeroAmount(amount: string): boolean {
  return /^-?0+(\.0+)?$/.test(amount.trim());
}

/** The invoice statuses that still owe, for which the invoice screen offers to pay (as the website). */
export function invoiceIsPayable(status: InvoiceStatus): boolean {
  return status === 'ISSUED' || status === 'DUE' || status === 'OVERDUE' || status === 'PARTLY_PAID';
}

/** Whether the invoice screen shows "Pay": a status that owes and a balance that is not zero. */
export function canPayInvoice(invoice: { readonly status: InvoiceStatus; readonly balance: MoneyAmount }): boolean {
  return invoiceIsPayable(invoice.status) && !isZeroAmount(invoice.balance.amount);
}

/** The time left on an approve-on-phone countdown, as minutes and seconds; null once it has run out. */
export function countdown(expiresAt: string | undefined, now: number): { readonly minutes: number; readonly seconds: number } | null {
  if (expiresAt === undefined) {
    return null;
  }
  const left = Math.ceil((Date.parse(expiresAt) - now) / 1000);
  if (!Number.isFinite(left) || left <= 0) {
    return null;
  }
  return { minutes: Math.floor(left / 60), seconds: left % 60 };
}

/**
 * How long to wait before reading a waiting attempt again: the answer's `pollAfterSeconds`, kept
 * between 5 and 60 seconds, or 10 without one (STATUS POLLING: poll while it is not final). The
 * bounds keep a wrong answer from flooding a 3G connection or freezing the screen.
 */
export function pollSeconds(pollAfterSeconds: number | undefined): number {
  if (pollAfterSeconds === undefined || !Number.isFinite(pollAfterSeconds)) {
    return 10;
  }
  return Math.max(5, Math.min(Math.round(pollAfterSeconds), 60));
}

/**
 * How long to wait before reading again after a read failed (no answer, 5xx, 429 with Retry-After):
 * the Retry-After, kept between 5 and 60 seconds like `pollSeconds`, or 10 without one.
 */
export function retryReadSeconds(retryAfterSeconds: number | undefined): number {
  if (retryAfterSeconds === undefined || !Number.isFinite(retryAfterSeconds)) {
    return 10;
  }
  return Math.max(5, Math.min(retryAfterSeconds, 60));
}

/**
 * The screen of one attempt (Design §10.5; billing.yaml PaymentStatus and CHECKOUT STATE):
 * - approve: an approve-on-phone prompt is out and its countdown runs;
 * - takingLonger: the countdown ran out but the gateway has not answered: NOT failed (§10.5: "a
 *   payment pending for minutes must not show as failed until the gateway confirms it");
 * - redirect: the gateway's page is waiting for the customer;
 * - starting: recorded, the gateway being asked;
 * - confirming: the customer acted, the gateway's confirmation is being checked (pending);
 * - paid: this attempt succeeded, or another one paid the invoice (`checkoutState` PAID);
 * - failed, expired, cancelled: confirmed by the gateway as not paid; try again;
 * - duplicate: paid twice; our team will contact the customer (Q7);
 * - refunded, disputed, reversed: what happened to a successful payment since.
 */
export type AttemptScreen =
  | 'approve'
  | 'takingLonger'
  | 'redirect'
  | 'starting'
  | 'confirming'
  | 'paid'
  | 'failed'
  | 'expired'
  | 'cancelled'
  | 'duplicate'
  | 'refunded'
  | 'disputed'
  | 'reversed';

export function attemptScreen(progress: Pick<PaymentAttemptProgress, 'attempt' | 'checkoutState'>, now: number): AttemptScreen {
  const { attempt, checkoutState } = progress;
  switch (attempt.status) {
    case 'SUCCEEDED':
      return 'paid';
    case 'DUPLICATE':
      return 'duplicate';
    case 'PARTIALLY_REFUNDED':
    case 'REFUNDED':
      return 'refunded';
    case 'DISPUTED':
      return 'disputed';
    case 'CHARGED_BACK':
      return 'reversed';
    default:
      break;
  }
  // An attempt that did not pay, while another one did: the invoice is paid.
  if (checkoutState === 'PAID') {
    return 'paid';
  }
  switch (attempt.status) {
    case 'FAILED':
      return 'failed';
    case 'EXPIRED':
      return 'expired';
    case 'CANCELLED':
      return 'cancelled';
    case 'CREATED':
      return 'starting';
    case 'PROCESSING':
    case 'VERIFICATION_PENDING':
      return 'confirming';
    default:
      if (attempt.customerAction === 'REDIRECT') {
        return 'redirect';
      }
      // Without an expiry there is no countdown to run out: the prompt is shown without one.
      if (attempt.customerActionExpiresAt === undefined) {
        return 'approve';
      }
      return countdown(attempt.customerActionExpiresAt, now) === null ? 'takingLonger' : 'approve';
  }
}

export type ChipLabel = 'pending' | 'paid' | 'failed' | 'expired' | 'cancelled' | 'awaiting' | 'review' | 'refunded';

/** The status chip of an attempt's screen (Figma "Status chip" 12:188 tone mapping). */
export const SCREEN_CHIP: Readonly<Record<AttemptScreen, { readonly tone: ChipTone; readonly icon?: IconName; readonly label: ChipLabel }>> = {
  approve: { tone: 'warning', icon: 'clockSmall', label: 'awaiting' },
  takingLonger: { tone: 'info', icon: 'clockSmall', label: 'pending' },
  redirect: { tone: 'warning', icon: 'clockSmall', label: 'awaiting' },
  starting: { tone: 'info', icon: 'clockSmall', label: 'pending' },
  confirming: { tone: 'info', icon: 'clockSmall', label: 'pending' },
  paid: { tone: 'success', icon: 'check', label: 'paid' },
  failed: { tone: 'danger', icon: 'alertCircleSmall', label: 'failed' },
  expired: { tone: 'neutral', icon: 'clockSmall', label: 'expired' },
  cancelled: { tone: 'neutral', label: 'cancelled' },
  duplicate: { tone: 'warning', icon: 'alertCircleSmall', label: 'review' },
  refunded: { tone: 'neutral', label: 'refunded' },
  disputed: { tone: 'warning', icon: 'alertCircleSmall', label: 'review' },
  reversed: { tone: 'danger', icon: 'alertCircleSmall', label: 'review' },
};

/** The screens that wait for the gateway: the attempt is read again while one of them is shown. */
export function isWaiting(screen: AttemptScreen): boolean {
  return screen === 'approve' || screen === 'takingLonger' || screen === 'redirect' || screen === 'starting' || screen === 'confirming';
}

/** The last digits of a masked phone number ("+**********01" gives "01"), or null. */
export function maskedPhoneEnding(masked: string | undefined): string | null {
  const digits = masked === undefined ? null : /([0-9]{2,4})$/.exec(masked);
  return digits === null ? null : digits[1]!;
}

/** A gateway's hosted page the app may open: an https URL without credentials, else null. */
export function safeCheckoutUrl(value: string | undefined): string | null {
  if (value === undefined) {
    return null;
  }
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return null;
  }
  return url.protocol === 'https:' && url.username === '' && url.password === '' && url.hostname !== '' ? url.toString() : null;
}

// ---------------------------------------------------------------------------------------------
// Starting a payment: the form's values, the API's answers, and the Idempotency-Key.
// ---------------------------------------------------------------------------------------------

/** Why a start did not go through. */
export type PaymentError =
  /** 409 payment-amount-changed: what is owed changed; the checkout is read again with a notice. */
  | 'amountChanged'
  /** 409 payment-in-progress: an attempt is being processed; wait for it. */
  | 'inProgress'
  /** 409 payment-state-conflict (and any other 409): nothing to pay now. */
  | 'stateChanged'
  /** 409 payment-attempts-exhausted. */
  | 'attemptsExhausted'
  /** 409 earlier-payment-awaiting: warn that approving both pays twice, then resend acknowledged. */
  | 'earlierAwaiting'
  /** 409 idempotency-request-in-progress: the same request is still being handled. */
  | 'requestInProgress'
  /** 422 idempotency-key-reused: start again (a new key). */
  | 'keyReused'
  /** 409 concurrent-change. */
  | 'concurrentChange'
  /** 503 payment-gateway-unavailable: the attempt is recorded, the gateway's answer unknown. */
  | 'gatewayUnavailable'
  /** Any other 5xx, a timeout, no answer or an unreadable one: it may or may not have started. */
  | 'unknownOutcome'
  | 'tooManyRequests'
  | 'notFound'
  | 'sessionEnded'
  | 'invalid'
  | 'generic';

function problemOf(error: ApiError): { readonly earlierAttempts?: unknown; readonly errors?: unknown } {
  return (error.problem ?? {}) as { readonly earlierAttempts?: unknown; readonly errors?: unknown };
}

/**
 * The website's paymentErrorOf, for the app's errors. The app cannot tell a connection that was
 * refused from an answer that was lost (both are `network`), so every `network` and `timeout`
 * error is an unknown outcome: the key is kept, and the customer is never told that nothing
 * happened.
 */
export function paymentErrorOf(error: unknown): PaymentError {
  if (error instanceof NotSignedInError) {
    return 'sessionEnded';
  }
  if (!(error instanceof ApiError)) {
    return 'generic';
  }
  if (error.kind !== 'http' || error.status === undefined) {
    return 'unknownOutcome';
  }
  const status = error.status;
  const type = error.problemType;
  if (status === 401) {
    return 'sessionEnded';
  }
  if (status === 404) {
    return 'notFound';
  }
  if (status === 409) {
    switch (type) {
      case PAYMENT_PROBLEMS.amountChanged:
        return 'amountChanged';
      case PAYMENT_PROBLEMS.inProgress:
        return 'inProgress';
      case PAYMENT_PROBLEMS.earlierAwaiting:
        return 'earlierAwaiting';
      case PAYMENT_PROBLEMS.attemptsExhausted:
        return 'attemptsExhausted';
      case PAYMENT_PROBLEMS.requestInProgress:
        return 'requestInProgress';
      case PAYMENT_PROBLEMS.concurrentChange:
        return 'concurrentChange';
      default:
        return 'stateChanged';
    }
  }
  if (status === 422) {
    return type === PAYMENT_PROBLEMS.keyReused ? 'keyReused' : 'invalid';
  }
  if (status === 429) {
    return 'tooManyRequests';
  }
  // The one documented 503: the attempt was recorded, the gateway's answer is unknown.
  if (status === 503 && type === PAYMENT_PROBLEMS.gatewayUnavailable) {
    return 'gatewayUnavailable';
  }
  // Any other server error (a gateway's 502 or 504 included): the start may or may not have
  // taken effect, so the customer is never told that nothing happened.
  if (status >= 500) {
    return 'unknownOutcome';
  }
  return 'generic';
}

/**
 * Whether the start may have created an attempt, so a resend must carry the SAME Idempotency-Key
 * and the same body (the API then answers with that attempt, never a second one): a lost answer,
 * any 5xx, and a request with the same key still being handled. After every other answer the API
 * started nothing, and the next request from the form gets a new key.
 */
export function keepsKey(error: PaymentError): boolean {
  return error === 'unknownOutcome' || error === 'gatewayUnavailable' || error === 'requestInProgress';
}

/** The errors after which the checkout is read again (the screen shows its new state with a notice). */
export const RELOAD_ERRORS = ['amountChanged', 'inProgress', 'stateChanged', 'attemptsExhausted'] as const satisfies readonly PaymentError[];
export type ReloadNotice = (typeof RELOAD_ERRORS)[number];

export function reloadNoticeOf(error: PaymentError | null): ReloadNotice | null {
  return RELOAD_ERRORS.find((notice) => notice === error) ?? null;
}

export type MethodFieldError = 'methodRequired' | 'methodNotAvailable';
export type PhoneFieldError = 'phoneRequired' | 'phoneInvalid' | 'phoneLimitReached';

export interface PayFieldErrors {
  readonly method?: MethodFieldError;
  readonly phone?: PhoneFieldError;
}

/** The 422 input errors the form can show at a field (billing.yaml PaymentInvalidInput). */
export function fieldErrorsOf(errors: unknown): PayFieldErrors {
  const fieldErrors: { method?: MethodFieldError; phone?: PhoneFieldError } = {};
  if (!Array.isArray(errors)) {
    return fieldErrors;
  }
  for (const error of errors as readonly Partial<InputError>[]) {
    if (error?.code === 'method_not_available') fieldErrors.method = 'methodNotAvailable';
    else if (error?.code === 'phone_number_required') fieldErrors.phone = 'phoneRequired';
    else if (error?.code === 'phone_number_invalid') fieldErrors.phone = 'phoneInvalid';
    else if (error?.code === 'phone_number_limit_reached') fieldErrors.phone = 'phoneLimitReached';
  }
  return fieldErrors;
}

function earlierAttemptsOf(value: unknown): readonly EarlierAttempt[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.flatMap((item: unknown) => {
    const candidate = item as Partial<EarlierAttempt> | null;
    return candidate !== null && typeof candidate === 'object' && typeof candidate.method === 'string' && (candidate.channel === 'SIGNED_IN' || candidate.channel === 'PAYMENT_LINK')
      ? [{ method: candidate.method, channel: candidate.channel }]
      : [];
  });
}

/** One request as it was sent, with its key: what a locked form sends again, unchanged. */
export interface PayRequest {
  readonly key: string;
  readonly input: CustomerPaymentAttemptInput;
}

/** The pay form's state between requests. */
export interface PayState {
  readonly error: PaymentError | null;
  readonly fieldErrors: PayFieldErrors;
  /** The key for the next request from the form: a new one after every answer that settled the last. */
  readonly key: string;
  /**
   * The request the screen shows again, read-only, to be resent unchanged with the same key: after
   * a lost answer, a 5xx or a request still being handled, and after the earlier-payment warning.
   * Null shows the form.
   */
  readonly locked: PayRequest | null;
  /**
   * Whether a request with the locked key may have started a payment: the key and the locked
   * request stay until an answer settles it (UNSETTLED_AFTER_UNCERTAIN).
   */
  readonly uncertain: boolean;
  /** The earlier attempts a 409 earlier-payment-awaiting named. */
  readonly earlierAttempts: readonly EarlierAttempt[];
  /** The API's correlation ID of the failure, shown as the error reference; never the problem's text. */
  readonly reference: string | null;
  /** Retry-After of a 429 or 503 in seconds, or null. */
  readonly retryAfterSeconds: number | null;
  /** Counts the answers, so a repeated error is announced again. */
  readonly attempt: number;
}

export function idlePayState(key: string): PayState {
  return { error: null, fieldErrors: {}, key, locked: null, uncertain: false, earlierAttempts: [], reference: null, retryAfterSeconds: null, attempt: 0 };
}

/**
 * The answers that do not settle a key whose request may have started a payment: the API keeps no
 * answer for them (billing.yaml RETRY: 5xx, 429, 409 concurrent-change and a request still being
 * handled), or they come before the key is looked at (401, 403, a connection refused). After such
 * an answer to a resend the attempt may still exist, so the key and the locked request stay. A
 * 422 (invalid, key reused) is a final answer for the key: it settles it.
 */
const UNSETTLED_AFTER_UNCERTAIN: ReadonlySet<PaymentError> = new Set<PaymentError>([
  'unknownOutcome',
  'gatewayUnavailable',
  'requestInProgress',
  'tooManyRequests',
  'concurrentChange',
  'sessionEnded',
  'generic',
]);

/** The state after a refused or unanswered start of `sent`. */
export function failedPayState(previous: PayState, error: unknown, sent: PayRequest, newKey: () => string): PayState {
  const answered = paymentErrorOf(error);
  // A request with this key may already have started a payment, and this answer does not settle
  // it: keep waiting for one that does, with the same key and the same request, and never say
  // that nothing happened.
  const uncertainBefore = previous.uncertain && previous.locked !== null && previous.locked.key === sent.key;
  const stillUncertain = uncertainBefore && UNSETTLED_AFTER_UNCERTAIN.has(answered);
  // "We couldn't start the payment" is not true while the first request's outcome is unknown.
  const shown: PaymentError = stillUncertain && (answered === 'generic' || answered === 'concurrentChange') ? 'unknownOutcome' : answered;
  const keep = keepsKey(shown) || stillUncertain;
  const earlier = shown === 'earlierAwaiting';
  const problem = error instanceof ApiError ? problemOf(error) : {};
  return {
    error: shown,
    fieldErrors: shown === 'invalid' ? fieldErrorsOf(problem.errors) : {},
    // The contract: after earlier-payment-awaiting, resend the same request with the flag and the
    // same key (nothing was kept; the key's fingerprint leaves the flag out). The flag is set on
    // the locked request, which is sent only when the customer presses "Send a new request anyway".
    key: keep || earlier ? sent.key : newKey(),
    locked: keep || earlier ? { key: sent.key, input: { ...sent.input, acknowledgeEarlierAttemptAwaiting: earlier || sent.input.acknowledgeEarlierAttemptAwaiting } } : null,
    // A warning about an earlier attempt does not settle this key either.
    uncertain: keepsKey(shown) || stillUncertain || (earlier && uncertainBefore),
    earlierAttempts: earlier ? earlierAttemptsOf(problem.earlierAttempts) : [],
    reference: error instanceof ApiError ? (error.correlationId ?? null) : null,
    retryAfterSeconds: error instanceof ApiError ? (error.retryAfterSeconds ?? null) : null,
    attempt: previous.attempt + 1,
  };
}

/** The values the customer chose, read again before a request: the API checks them again. */
export interface PayChoice {
  readonly method: PaymentMethod | undefined;
  /** The number as typed (never logged). */
  readonly phoneInput: string;
}

/**
 * The start's body (billing.yaml CustomerPaymentAttemptInput), or the fields to correct. The phone
 * number is sent only for a method that prompts one (the API refuses it for any other), in E.164
 * through `toE164`. The amount is the checkout's `amountToPay`, sent back as `expectedAmount`: the
 * API refuses the start when what is owed changed since (409 payment-amount-changed).
 */
export function startInput(
  choice: PayChoice,
  amountToPay: MoneyAmount,
  toE164: (input: string) => string | undefined,
): { readonly ok: true; readonly input: CustomerPaymentAttemptInput } | { readonly ok: false; readonly fieldErrors: PayFieldErrors } {
  const { method } = choice;
  if (method === undefined) {
    return { ok: false, fieldErrors: { method: 'methodRequired' } };
  }
  let phoneNumber: string | undefined;
  if (method.requiresPhoneNumber) {
    const typed = choice.phoneInput.trim();
    if (typed === '') {
      return { ok: false, fieldErrors: { phone: 'phoneRequired' } };
    }
    phoneNumber = toE164(typed);
    if (phoneNumber === undefined) {
      return { ok: false, fieldErrors: { phone: 'phoneInvalid' } };
    }
  }
  return {
    ok: true,
    input: {
      method: method.code,
      expectedAmount: { amount: amountToPay.amount, currency: amountToPay.currency },
      ...(phoneNumber !== undefined ? { phoneNumber } : {}),
      acknowledgeEarlierAttemptAwaiting: false,
    },
  };
}

/** "1 min" for the Retry-After seconds of a 429, rounded up; null without one. */
export function retryMinutes(seconds: number | null): number | null {
  return seconds === null ? null : Math.max(1, Math.ceil(seconds / 60));
}
