import type { Locale } from "@home-service/i18n/website";

import type { ChipTone } from "@/components/ui/ui";
import type { IconName } from "@/components/ui/icons";
import type {
  Checkout,
  CustomerPaymentAttempt,
  InvoiceStatus,
  PaymentAttemptProgress,
  PaymentMethod,
  PaymentMethodGroup,
  PaymentStatus,
  ReceiptPaymentStatus,
} from "@/lib/api/billing";
import { BILLING_PROBLEMS } from "@/lib/api/billing-problems";
import { PROBLEM_TYPES, type ApiProblem, type EarlierAttempt, type InputError } from "@/lib/api/http";

/*
 * The pay flow's rules as the screens need them (billing.yaml "CHECKOUT STATE", "THE PAYMENT
 * STATUS", "RETRY"; Design §10.5). Pure functions, tested without a server, shared by the signed-in
 * checkout (P1.W1c) and the payment-link checkout (P1.D3). Nothing here calculates an amount: every
 * amount is the API's MoneyAmount, shown as it came (lib/format/money.ts).
 */

/** Design §10.5: methods grouped Mobile money, Bank wallets, Cards, Bank transfer, in this order. */
export const METHOD_GROUP_ORDER: readonly PaymentMethodGroup[] = ["MOBILE_MONEY", "BANK_WALLET", "CARD", "BANK_TRANSFER"];

/** The statuses of an attempt that is not final (billing.yaml PaymentStatus): the waiting screens. */
const NOT_FINAL: readonly PaymentStatus[] = ["CREATED", "AWAITING_CUSTOMER_ACTION", "PROCESSING", "VERIFICATION_PENDING"];

export function isFinal(status: PaymentStatus): boolean {
  return !NOT_FINAL.includes(status);
}

/** The method's name in the page's language, else English, else the first the market has. */
export function methodName(locale: Locale, method: Pick<PaymentMethod, "code" | "names">): string {
  return method.names.find((name) => name.language === locale)?.name ?? method.names.find((name) => name.language === "en")?.name ?? method.names[0]?.name ?? method.code;
}

/** The name of a method known only by its code (an attempt, a receipt), from the market's methods. */
export function methodNameOf(locale: Locale, code: string, methods: readonly PaymentMethod[]): string {
  const method = methods.find((candidate) => candidate.code === code);
  return method === undefined ? code : methodName(locale, method);
}

/**
 * The letters in a method's logo slot (Figma "Payment method row" 15:629). The contract's `iconUrl`
 * is an image on another host, which the checkout never loads (no third-party image on a payment
 * page); the initials stand in until the logos are served from the website.
 * OPEN-QUESTION (method logos; listed in the P1.W1c pull request): billing serves logos from the
 * website's own origin, or the website ships them.
 */
export function methodInitials(name: string): string {
  const words = name.replace(/\(.*?\)/g, "").split(/\s+/).filter((word) => word !== "");
  const letters = words.length > 1 ? words.slice(0, 2).map((word) => Array.from(word)[0] ?? "") : Array.from(words[0] ?? "").slice(0, 2);
  return letters.join("").toUpperCase();
}

/** The checkout's methods by group, in the design's group order and the API's order within a group. */
export function groupMethods(methods: readonly PaymentMethod[]): { readonly group: PaymentMethodGroup; readonly methods: readonly PaymentMethod[] }[] {
  return METHOD_GROUP_ORDER.flatMap((group) => {
    const inGroup = methods.filter((method) => method.group === group);
    return inGroup.length > 0 ? [{ group, methods: inGroup }] : [];
  });
}

/** One method as the pay form lists it: its name in the page's language and the letters of its logo slot. */
export interface PayMethodOption {
  readonly code: string;
  readonly name: string;
  readonly initials: string;
  readonly approveOnPhone: boolean;
  readonly requiresPhoneNumber: boolean;
}

export interface PayMethodGroupOption {
  readonly group: PaymentMethodGroup;
  readonly methods: readonly PayMethodOption[];
}

/** The checkout's methods as the pay form lists them, grouped and in the design's order. */
export function payMethodGroups(locale: Locale, methods: readonly PaymentMethod[]): PayMethodGroupOption[] {
  return groupMethods(methods).map(({ group, methods: inGroup }) => ({
    group,
    methods: inGroup.map((method) => {
      const name = methodName(locale, method);
      return { code: method.code, name, initials: methodInitials(name), approveOnPhone: method.customerAction === "APPROVE_ON_PHONE", requiresPhoneNumber: method.requiresPhoneNumber };
    }),
  }));
}

/** The newest attempt that is not final: the one an IN_PROGRESS checkout waits for (attempts are newest first). */
export function pendingAttempt(checkout: Pick<Checkout, "attempts">): CustomerPaymentAttempt | null {
  return checkout.attempts.find((attempt) => !isFinal(attempt.status)) ?? null;
}

/** The latest attempt when it did not work (FAILED, EXPIRED, CANCELLED): a PAYABLE checkout says why. */
export function lastUnsuccessfulAttempt(checkout: Pick<Checkout, "attempts">): CustomerPaymentAttempt | null {
  const latest = checkout.attempts[0];
  return latest !== undefined && (latest.status === "FAILED" || latest.status === "EXPIRED" || latest.status === "CANCELLED") ? latest : null;
}

/** A decimal string that is zero ("0", "0.00"): no arithmetic, only the string's digits. */
export function isZeroAmount(amount: string): boolean {
  return /^-?0+(\.0+)?$/.test(amount.trim());
}

/** The invoice statuses that still owe, for which the invoice page offers to pay. */
export function invoiceIsPayable(status: InvoiceStatus): boolean {
  return status === "ISSUED" || status === "DUE" || status === "OVERDUE" || status === "PARTLY_PAID";
}

/** Figma "Status chip" tone mapping: Success = paid, Warning = due, Danger = overdue, Info = processing. */
export const INVOICE_STATUS_CHIP: Record<InvoiceStatus, { readonly tone: ChipTone; readonly icon: IconName }> = {
  DRAFT: { tone: "neutral", icon: "file-text" },
  ISSUED: { tone: "warning", icon: "clock" },
  DUE: { tone: "warning", icon: "clock" },
  OVERDUE: { tone: "danger", icon: "alert-circle" },
  PARTLY_PAID: { tone: "warning", icon: "clock" },
  PAID: { tone: "success", icon: "check" },
  VOID: { tone: "neutral", icon: "close-small" },
  WRITTEN_OFF: { tone: "neutral", icon: "close-small" },
};

export const RECEIPT_STATUS_CHIP: Record<ReceiptPaymentStatus, { readonly tone: ChipTone; readonly icon: IconName }> = {
  SUCCEEDED: { tone: "success", icon: "check" },
  PARTIALLY_REFUNDED: { tone: "neutral", icon: "refresh-small" },
  REFUNDED: { tone: "neutral", icon: "refresh-small" },
  DISPUTED: { tone: "warning", icon: "alert-circle" },
  CHARGED_BACK: { tone: "danger", icon: "alert-circle" },
};

/** The time left on an approve-on-phone countdown, as minutes and seconds; null once it has run out. */
export function countdown(expiresAt: string | undefined, now: number): { readonly minutes: number; readonly seconds: number } | null {
  if (expiresAt === undefined) return null;
  const left = Math.ceil((Date.parse(expiresAt) - now) / 1000);
  if (!Number.isFinite(left) || left <= 0) return null;
  return { minutes: Math.floor(left / 60), seconds: left % 60 };
}

/**
 * The screen of one attempt (Design §10.5; billing.yaml PaymentStatus and CHECKOUT STATE):
 * - approve: an approve-on-phone prompt is out and its countdown runs;
 * - takingLonger: the countdown ran out but the gateway has not answered: NOT failed (§10.5:
 *   "a payment pending for minutes must not show as failed until the gateway confirms it");
 * - redirect: the gateway's page is waiting for the customer;
 * - starting: recorded, the gateway being asked;
 * - confirming: the customer acted, the gateway's confirmation is being checked (pending);
 * - paid: this attempt succeeded, or another one paid the invoice (`checkoutState` PAID);
 * - failed, expired, cancelled: confirmed by the gateway as not paid; try again;
 * - duplicate: paid twice; our team will contact the customer (Q7);
 * - refunded, disputed, reversed: what happened to a successful payment since (P1.D4).
 */
export type AttemptScreen =
  | "approve"
  | "takingLonger"
  | "redirect"
  | "starting"
  | "confirming"
  | "paid"
  | "failed"
  | "expired"
  | "cancelled"
  | "duplicate"
  | "refunded"
  | "disputed"
  | "reversed";

export function attemptScreen(progress: Pick<PaymentAttemptProgress, "attempt" | "checkoutState">, now: number): AttemptScreen {
  const { attempt, checkoutState } = progress;
  switch (attempt.status) {
    case "SUCCEEDED":
      return "paid";
    case "DUPLICATE":
      return "duplicate";
    case "PARTIALLY_REFUNDED":
    case "REFUNDED":
      return "refunded";
    case "DISPUTED":
      return "disputed";
    case "CHARGED_BACK":
      return "reversed";
    default:
      break;
  }
  // An attempt that did not pay, while another one did: the invoice is paid.
  if (checkoutState === "PAID") return "paid";
  switch (attempt.status) {
    case "FAILED":
      return "failed";
    case "EXPIRED":
      return "expired";
    case "CANCELLED":
      return "cancelled";
    case "CREATED":
      return "starting";
    case "PROCESSING":
    case "VERIFICATION_PENDING":
      return "confirming";
    default:
      if (attempt.customerAction === "REDIRECT") return "redirect";
      // Without an expiry there is no countdown to run out: the prompt is shown without one.
      if (attempt.customerActionExpiresAt === undefined) return "approve";
      return countdown(attempt.customerActionExpiresAt, now) === null ? "takingLonger" : "approve";
  }
}

/** The status chip of an attempt's screen. */
export const SCREEN_CHIP: Record<AttemptScreen, { readonly tone: ChipTone; readonly icon: IconName; readonly label: "pending" | "paid" | "failed" | "expired" | "cancelled" | "awaiting" | "review" | "refunded" }> = {
  approve: { tone: "warning", icon: "clock", label: "awaiting" },
  takingLonger: { tone: "info", icon: "clock", label: "pending" },
  redirect: { tone: "warning", icon: "clock", label: "awaiting" },
  starting: { tone: "info", icon: "clock", label: "pending" },
  confirming: { tone: "info", icon: "clock", label: "pending" },
  paid: { tone: "success", icon: "check", label: "paid" },
  failed: { tone: "danger", icon: "alert-circle", label: "failed" },
  expired: { tone: "neutral", icon: "clock", label: "expired" },
  cancelled: { tone: "neutral", icon: "close-small", label: "cancelled" },
  duplicate: { tone: "warning", icon: "alert-circle", label: "review" },
  refunded: { tone: "neutral", icon: "refresh-small", label: "refunded" },
  disputed: { tone: "warning", icon: "alert-circle", label: "review" },
  reversed: { tone: "danger", icon: "alert-circle", label: "review" },
};

/** The last digits of a masked phone number ("+**********01" gives "01"), or null. */
export function maskedPhoneEnding(masked: string | undefined): string | null {
  const digits = masked === undefined ? null : /([0-9]{2,4})$/.exec(masked);
  return digits === null ? null : digits[1]!;
}

/** A gateway's hosted page the website may send the customer to: an https URL without credentials. */
export function safeCheckoutUrl(value: string | undefined): string | null {
  if (value === undefined) return null;
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return null;
  }
  return url.protocol === "https:" && url.username === "" && url.password === "" ? url.toString() : null;
}

// ---------------------------------------------------------------------------------------------
// Starting a payment: the form's values, the API's answers, and the Idempotency-Key.
// ---------------------------------------------------------------------------------------------

/** Why a start did not go through. */
export type PaymentError =
  /** 409 payment-amount-changed: what is owed changed; the checkout is shown again with the new amount. */
  | "amountChanged"
  /** 409 payment-in-progress: an attempt is being processed; wait for it. */
  | "inProgress"
  /** 409 payment-state-conflict: nothing to pay now (paid, closed, in a combined payment). */
  | "stateChanged"
  /** 409 payment-attempts-exhausted. */
  | "attemptsExhausted"
  /** 409 earlier-payment-awaiting: warn that approving both pays twice, then resend acknowledged. */
  | "earlierAwaiting"
  /** 409 idempotency-request-in-progress: the same request is still being handled. */
  | "requestInProgress"
  /** 422 idempotency-key-reused: start again (a new key). */
  | "keyReused"
  /** 409 concurrent-change. */
  | "concurrentChange"
  /** 503 payment-gateway-unavailable: the attempt is recorded, the gateway's answer unknown. */
  | "gatewayUnavailable"
  /** Any other 5xx or no usable answer: it may or may not have started. */
  | "unknownOutcome"
  | "tooManyRequests"
  | "notFound"
  /** A payment link that expired or was revoked (410), or that no link has (404). */
  | "linkExpired"
  | "linkInvalid"
  | "sessionEnded"
  | "invalid"
  | "generic";

export function paymentErrorOf(problem: ApiProblem, channel: "signedIn" | "link" = "signedIn"): PaymentError {
  const { status, type } = problem;
  if (status === 401) return "sessionEnded";
  if (channel === "link" && status === 410) return "linkExpired";
  // 404: no link has this token. A link's 400 ("the body or the token is malformed") has no code
  // that tells the two apart; the website checks the token's format before every call
  // (lib/api/payment-links.ts), so a 400 is a malformed body: the generic error with its reference.
  if (channel === "link" && status === 404) return "linkInvalid";
  if (status === 404) return "notFound";
  if (status === 409) {
    switch (type) {
      case BILLING_PROBLEMS.amountChanged:
        return "amountChanged";
      case BILLING_PROBLEMS.inProgress:
        return "inProgress";
      case BILLING_PROBLEMS.earlierAwaiting:
        return "earlierAwaiting";
      case BILLING_PROBLEMS.attemptsExhausted:
        return "attemptsExhausted";
      case PROBLEM_TYPES.idempotencyInProgress:
        return "requestInProgress";
      case PROBLEM_TYPES.concurrentChange:
        return "concurrentChange";
      default:
        return "stateChanged";
    }
  }
  if (status === 422) return type === PROBLEM_TYPES.idempotencyKeyReused ? "keyReused" : "invalid";
  if (status === 429) return "tooManyRequests";
  // The one documented 503: the attempt was recorded, the gateway's answer is unknown.
  if (status === 503 && type === BILLING_PROBLEMS.gatewayUnavailable) return "gatewayUnavailable";
  // Any other server error (a gateway's 502 or 504 included) or no usable answer: the start may or
  // may not have taken effect, so the customer is never told that nothing happened.
  if (status !== null && status >= 500) return "unknownOutcome";
  if (status === null && problem.mayHaveTakenEffect === true) return "unknownOutcome";
  return "generic";
}

/**
 * Whether the start may have created an attempt, so a retry must send the SAME Idempotency-Key and
 * the same body (the API then answers with that attempt, never a second one): a lost answer, any
 * 5xx, and a request with the same key still being handled. After every other answer the API
 * started nothing, and the next submission gets a new key.
 */
export function keepsKey(error: PaymentError): boolean {
  return error === "unknownOutcome" || error === "gatewayUnavailable" || error === "requestInProgress";
}

/** The errors after which the checkout is read again (the page shows its new state with a notice). */
export const RELOAD_ERRORS = ["amountChanged", "inProgress", "stateChanged", "attemptsExhausted"] as const satisfies readonly PaymentError[];
export type ReloadNotice = (typeof RELOAD_ERRORS)[number];

export function reloadNoticeOf(value: unknown): ReloadNotice | null {
  return RELOAD_ERRORS.find((notice) => notice === value) ?? null;
}

export type MethodFieldError = "methodRequired" | "methodNotAvailable";
export type PhoneFieldError = "phoneRequired" | "phoneInvalid" | "phoneLimitReached";

export interface PayFieldErrors {
  readonly method?: MethodFieldError;
  readonly phone?: PhoneFieldError;
}

/** The 422 input errors the form can show at a field (billing.yaml PaymentInvalidInput). */
export function fieldErrorsOf(errors: readonly InputError[]): PayFieldErrors {
  const fieldErrors: { method?: MethodFieldError; phone?: PhoneFieldError } = {};
  for (const error of errors) {
    if (error.code === "method_not_available") fieldErrors.method = "methodNotAvailable";
    else if (error.code === "phone_number_required") fieldErrors.phone = "phoneRequired";
    else if (error.code === "phone_number_invalid") fieldErrors.phone = "phoneInvalid";
    else if (error.code === "phone_number_limit_reached") fieldErrors.phone = "phoneLimitReached";
  }
  return fieldErrors;
}

/** What the customer chose and typed, given back to the form after an error. */
export interface PayInputs {
  readonly method: string;
  readonly phone: string;
}

/** The pay form's state between submissions (useActionState). */
export interface PayFormState {
  readonly error: PaymentError | null;
  readonly fieldErrors: PayFieldErrors;
  readonly inputs: PayInputs;
  /** The key for the next submission: kept while an attempt may exist (keepsKey), else a new one. */
  readonly idempotencyKey: string | null;
  /**
   * The form shows the same request again, unchanged, to be resent with the same key: after a
   * lost answer, a 503 or a request still being handled, and after the earlier-payment warning.
   */
  readonly locked: boolean;
  /** Whether the locked request carries `acknowledgeEarlierAttemptAwaiting: true`. */
  readonly acknowledged: boolean;
  /**
   * Whether a request with this key may have started a payment (a lost answer, a 5xx, a request
   * still being handled): the key and the locked request stay until an answer settles it
   * (uncertainOutcome). Sent back as the hidden `uncertain` field, so it survives a post without
   * JavaScript, which starts from the initial state.
   */
  readonly uncertain: boolean;
  /** The earlier attempts a 409 earlier-payment-awaiting named. */
  readonly earlierAttempts: readonly EarlierAttempt[];
  /** The API's correlation ID of the failure, shown as the error reference. */
  readonly reference: string | null;
  /** Retry-After of a 429 or 503 in seconds, or null. */
  readonly retryAfterSeconds: number | null;
  /** Counts the submissions, so a repeated error is focused again. */
  readonly attempt: number;
}

export const IDLE_PAY_FORM: PayFormState = {
  error: null,
  fieldErrors: {},
  inputs: { method: "", phone: "" },
  idempotencyKey: null,
  locked: false,
  acknowledged: false,
  uncertain: false,
  earlierAttempts: [],
  reference: null,
  retryAfterSeconds: null,
  attempt: 0,
};

/** The form's values, read without trusting them: the API checks the method, amount and number again. */
export interface PayFormValues {
  readonly method: string;
  readonly phoneInput: string;
  /** The `amountToPay` the page showed, sent back as `expectedAmount`. */
  readonly expectedAmount: { readonly amount: string; readonly currency: string };
  /** The methods that need a phone number to prompt, as the page listed them. */
  readonly phoneMethods: readonly string[];
  readonly acknowledged: boolean;
  /** The hidden `uncertain` field: an earlier request with this key may have started a payment. */
  readonly uncertain: boolean;
  readonly idempotencyKey: string | null;
}

const METHOD_CODE = /^[a-z0-9][a-z0-9-]{0,39}$/;
const AMOUNT = /^[0-9]{1,15}(\.[0-9]{1,4})?$/;
const CURRENCY = /^[A-Z]{3}$/;
const KEY = /^[A-Za-z0-9-]{16,64}$/;
export const PHONE_INPUT_MAX_LENGTH = 20;

function text(formData: FormData, name: string, max: number): string {
  const value = formData.get(name);
  return typeof value === "string" ? value.slice(0, max) : "";
}

/** The pay form's fields, or null when the page's own hidden fields are not what it rendered. */
export function readPayForm(formData: FormData): PayFormValues | null {
  const amount = text(formData, "expectedAmount", 40);
  const currency = text(formData, "expectedCurrency", 3);
  if (!AMOUNT.test(amount) || !CURRENCY.test(currency)) return null;
  const key = text(formData, "idempotencyKey", 64);
  return {
    method: text(formData, "method", 40),
    phoneInput: text(formData, "phone", 40).trim(),
    expectedAmount: { amount, currency },
    phoneMethods: text(formData, "phoneMethods", 2000)
      .split(",")
      .filter((code) => METHOD_CODE.test(code)),
    acknowledged: formData.get("acknowledge") === "true",
    uncertain: formData.get("uncertain") === "1",
    idempotencyKey: KEY.test(key) ? key : null,
  };
}

/** The start's body without the link's token (billing.yaml CustomerPaymentAttemptInput). */
export interface StartInput {
  readonly method: string;
  readonly expectedAmount: { readonly amount: string; readonly currency: string };
  readonly phoneNumber?: string;
  readonly acknowledgeEarlierAttemptAwaiting: boolean;
}

/**
 * The start's body (billing.yaml CustomerPaymentAttemptInput, without the link's token), or the
 * fields to correct. The phone number is sent only for a method that prompts one (the API refuses
 * it for any other), in E.164 through `toE164` with the market's numbering plan.
 */
export function startInput(
  values: PayFormValues,
  toE164: (input: string) => string | null,
): { readonly ok: true; readonly input: StartInput } | { readonly ok: false; readonly fieldErrors: PayFieldErrors } {
  if (!METHOD_CODE.test(values.method)) return { ok: false, fieldErrors: { method: "methodRequired" } };
  const needsPhone = values.phoneMethods.includes(values.method);
  let phoneNumber: string | undefined;
  if (needsPhone) {
    if (values.phoneInput === "") return { ok: false, fieldErrors: { phone: "phoneRequired" } };
    const e164 = toE164(values.phoneInput);
    if (e164 === null) return { ok: false, fieldErrors: { phone: "phoneInvalid" } };
    phoneNumber = e164;
  }
  return {
    ok: true,
    input: {
      method: values.method,
      expectedAmount: values.expectedAmount,
      ...(phoneNumber !== undefined ? { phoneNumber } : {}),
      acknowledgeEarlierAttemptAwaiting: values.acknowledged,
    },
  };
}

/** What the form shows again: the method, and the number as the customer typed it (never logged). */
export function payInputs(values: PayFormValues): PayInputs {
  return { method: METHOD_CODE.test(values.method) ? values.method : "", phone: values.phoneInput.slice(0, PHONE_INPUT_MAX_LENGTH) };
}

/**
 * The answers that do not settle a key whose request may have started a payment: the API keeps no
 * answer for them (billing.yaml RETRY: 5xx, 429, 409 concurrent-change and a request still being
 * handled), or they come before the key is looked at (401, 403, a connection refused). After such
 * an answer to a retry the attempt may still exist, so the key and the locked request stay.
 */
const UNSETTLED_AFTER_UNCERTAIN: ReadonlySet<PaymentError> = new Set<PaymentError>(["unknownOutcome", "gatewayUnavailable", "requestInProgress", "tooManyRequests", "concurrentChange", "sessionEnded", "generic"]);

/** The state after a refused or unanswered start. */
export function failedPayState(previous: PayFormState, problem: ApiProblem, values: PayFormValues, sentKey: string, newKey: () => string, channel: "signedIn" | "link" = "signedIn"): PayFormState {
  const answered = paymentErrorOf(problem, channel);
  // An earlier request with this key may have started a payment (this state, or the hidden field
  // of a post without JavaScript), and this answer does not settle it: keep waiting for one that
  // does, with the same key and the same request, and never say that nothing happened.
  const uncertainBefore = (previous.uncertain && previous.idempotencyKey === sentKey) || values.uncertain;
  const stillUncertain = uncertainBefore && UNSETTLED_AFTER_UNCERTAIN.has(answered);
  // "We couldn't start the payment" is not true while the first request's outcome is unknown.
  const error: PaymentError = stillUncertain && (answered === "generic" || answered === "concurrentChange") ? "unknownOutcome" : answered;
  const keep = keepsKey(error) || stillUncertain;
  const earlier = error === "earlierAwaiting";
  return {
    error,
    fieldErrors: error === "invalid" ? fieldErrorsOf(problem.errors) : {},
    inputs: payInputs(values),
    // The contract: after earlier-payment-awaiting, resend the same request with the flag and the
    // same key (nothing was kept; the key's fingerprint leaves the flag out).
    idempotencyKey: keep || earlier ? sentKey : newKey(),
    locked: keep || earlier,
    acknowledged: earlier || (keep && values.acknowledged),
    // A warning about an earlier attempt does not settle this key either.
    uncertain: keepsKey(error) || stillUncertain || (earlier && uncertainBefore),
    earlierAttempts: earlier ? (problem.earlierAttempts ?? []) : [],
    reference: problem.correlationId,
    retryAfterSeconds: problem.retryAfterSeconds,
    attempt: previous.attempt + 1,
  };
}

/** A form error that names a field (focus moves there) rather than the whole request. */
export function hasFieldErrors(state: Pick<PayFormState, "fieldErrors">): boolean {
  return state.fieldErrors.method !== undefined || state.fieldErrors.phone !== undefined;
}

/** "1 min" for the Retry-After seconds of a 429, rounded up; null without one. */
export function retryMinutes(seconds: number | null): number | null {
  return seconds === null ? null : Math.max(1, Math.ceil(seconds / 60));
}
