import type { OfferAcceptance } from "@/lib/api/booking";
import { BOOKING_PROBLEMS } from "@/lib/api/booking-problems";
import type { ApiProblem } from "@/lib/api/http";
import { PROBLEM_TYPES } from "@/lib/api/http";

/*
 * The results of the request and offer actions (actions.ts), as the forms show them. Pure
 * functions, tested without a server. Messages and reasons are personal data: never logged.
 */

/** booking.yaml WithdrawalInput.reason and RejectionInput.reason. */
export const REASON_MAX_LENGTH = 500;
/** booking.yaml ClarificationResponseInput.message. */
export const REPLY_MAX_LENGTH = 2000;

export type TextProblem = "required" | "tooLong" | "invalid";

/**
 * A free-text value from a form: trimmed, at most `maxLength` characters (counted as the API
 * counts them, in code points), never a NUL character, which the API refuses (booking.yaml
 * customerNotes). Optional values may be empty (null).
 */
export function readText(value: FormDataEntryValue | null, maxLength: number, required: boolean): { ok: true; value: string | null } | { ok: false; problem: TextProblem } {
  const text = typeof value === "string" ? value.trim() : "";
  if (text === "") return required ? { ok: false, problem: "required" } : { ok: true, value: null };
  if (text.includes("\u0000")) return { ok: false, problem: "invalid" };
  if (Array.from(text).length > maxLength) return { ok: false, problem: "tooLong" };
  return { ok: true, value: text };
}

/** Why a request or offer action did not go through. */
export type BookingError =
  /** booking-state-conflict: the request or offer is no longer in a state that allows it. */
  | "stateChanged"
  /** concurrent-change: someone changed it at the same moment; reloading shows the new state. */
  | "concurrentChange"
  /** booking-unavailable (503): nothing was created; the same call can be repeated later. */
  | "unavailable"
  /** A server error or no usable answer: the call may or may not have taken effect. */
  | "unknownOutcome"
  | "notFound"
  | "tooManyRequests"
  | "sessionEnded"
  | "invalid"
  | "generic";

export function bookingErrorOf(problem: ApiProblem): BookingError {
  if (problem.status === 401) return "sessionEnded";
  if (problem.status === 404) return "notFound";
  if (problem.status === 409) return problem.type === PROBLEM_TYPES.concurrentChange ? "concurrentChange" : "stateChanged";
  if (problem.status === 422) return "invalid";
  if (problem.status === 429) return "tooManyRequests";
  if (problem.status === 503 && problem.type === BOOKING_PROBLEMS.unavailable) return "unavailable";
  // A server error (5xx, a gateway's 502 or 504 included) or no usable answer: the call may or may
  // not have taken effect, so the customer is never told that nothing changed.
  if (problem.status !== null && problem.status >= 500) return "unknownOutcome";
  if (problem.status === null && problem.mayHaveTakenEffect === true) return "unknownOutcome";
  return "generic";
}

/** A form's state between submissions (useActionState). */
export interface BookingFormState {
  readonly error: BookingError | null;
  readonly fieldError: TextProblem | null;
  /** The text the customer typed, given back after an error so it is not lost. */
  readonly text: string;
  /** The API's correlation ID of the failure, shown as the error reference. */
  readonly reference: string | null;
  /** Retry-After of a 429 or 503, in minutes rounded up, or null. */
  readonly minutes: number | null;
  /** Counts the submissions, so a repeated error moves the focus to it again. */
  readonly attempt: number;
}

export const IDLE_BOOKING_FORM: BookingFormState = { error: null, fieldError: null, text: "", reference: null, minutes: null, attempt: 0 };

export function failedState(previous: BookingFormState, problem: ApiProblem, text = ""): BookingFormState {
  return {
    error: bookingErrorOf(problem),
    fieldError: null,
    text,
    reference: problem.correlationId,
    minutes: problem.retryAfterSeconds === null ? null : Math.max(1, Math.ceil(problem.retryAfterSeconds / 60)),
    attempt: previous.attempt + 1,
  };
}

export function fieldState(previous: BookingFormState, fieldError: TextProblem, text: string): BookingFormState {
  return { ...IDLE_BOOKING_FORM, error: "invalid", fieldError, text: text.slice(0, 4000), attempt: previous.attempt + 1 };
}

/** The accept form: the acceptance once it went through (shown in place of the buttons). */
export interface AcceptFormState extends BookingFormState {
  readonly acceptance: OfferAcceptance | null;
}

export const IDLE_ACCEPT_FORM: AcceptFormState = { ...IDLE_BOOKING_FORM, acceptance: null };

/** The result of a request page's withdraw form or reply, from `?status=` after the redirect. */
export type RequestPageStatus = "withdrawn" | "replied" | "rejected";

const PAGE_STATUSES: readonly RequestPageStatus[] = ["withdrawn", "replied", "rejected"];

export function requestPageStatus(value: unknown): RequestPageStatus | null {
  return PAGE_STATUSES.find((status) => status === value) ?? null;
}

/** A form field holding a whole number the API gave (lock version, offer version). */
export function wholeNumberOf(value: FormDataEntryValue | null, minimum: number): number | null {
  if (typeof value !== "string" || !/^[0-9]{1,15}$/.test(value)) return null;
  const number = Number(value);
  return number >= minimum ? number : null;
}
