import type { Locale } from "@home-service/i18n/website";

import type { ApiProblem } from "@/lib/api/http";
import { isLocalPath } from "@/lib/session/cookies";

/*
 * What the sign-in forms show for each answer of identity (identity.yaml). Pure functions, so the
 * mapping is tested without a server. The texts are in websiteSignIn's `errors.*` and `locked.*`.
 */

export type SignInError =
  | "phoneInvalid"
  | "phoneRejected"
  | "tooManyCodes"
  | "unavailable"
  | "generic"
  | "notConfigured"
  | "codeFormat"
  | "codeWrong";

export interface SignInFormState {
  readonly error: SignInError | null;
  /** Whole minutes until a rate limit ends (Retry-After rounded up), or null when not known. */
  readonly minutes: number | null;
  /** The API's correlation ID, for an unexpected error. */
  readonly reference: string | null;
  /** What the customer typed, so the field keeps it after an error. Never logged. */
  readonly phone: string;
  /** True after a new code was sent. */
  readonly resent: boolean;
}

export const IDLE: SignInFormState = { error: null, minutes: null, reference: null, phone: "", resent: false };

export function minutesOf(seconds: number | null): number | null {
  return seconds === null ? null : Math.max(1, Math.ceil(seconds / 60));
}

/** requestSignInChallenge (also a resend): 400 the number cannot get codes, 429 limited or locked, 503 down. */
export function challengeFailure(problem: ApiProblem, phone: string): SignInFormState {
  const base = { ...IDLE, phone };
  switch (problem.status) {
    case 400:
      return { ...base, error: "phoneRejected" };
    case 429:
      return { ...base, error: "tooManyCodes", minutes: minutesOf(problem.retryAfterSeconds) };
    case 503:
      return { ...base, error: "unavailable" };
    case null:
      return { ...base, error: "unavailable" };
    default:
      return { ...base, error: "generic", reference: problem.correlationId };
  }
}

export type VerificationFailure =
  | { readonly kind: "form"; readonly state: SignInFormState }
  /** Too many wrong codes or tries: sign-in is paused (Figma "01 Sign-in / Locked out"). */
  | { readonly kind: "locked"; readonly minutes: number | null };

/** verifySignInChallenge: 401 wrong, expired or used code (identity never says which), 429 locked. */
export function verificationFailure(problem: ApiProblem): VerificationFailure {
  switch (problem.status) {
    case 400:
      return { kind: "form", state: { ...IDLE, error: "codeFormat" } };
    case 401:
      return { kind: "form", state: { ...IDLE, error: "codeWrong" } };
    case 429:
      return { kind: "locked", minutes: minutesOf(problem.retryAfterSeconds) };
    case 503:
    case null:
      return { kind: "form", state: { ...IDLE, error: "unavailable" } };
    default:
      return { kind: "form", state: { ...IDLE, error: "generic", reference: problem.correlationId } };
  }
}

/** The code as the customer typed it, without spaces, if it has exactly `length` digits. */
export function normalizeCode(input: string, length: number): string | null {
  const code = input.replace(/\s/g, "");
  return new RegExp(`^[0-9]{${length}}$`).test(code) ? code : null;
}

/** Where to go after sign-in: the `next` parameter if it is a path of this website, else the account. */
export function returnPath(next: unknown, locale: Locale): string {
  if (typeof next === "string" && isLocalPath(next) && !next.includes("/sign-in")) return next;
  return `/${locale}/account`;
}

/** Whole seconds from now until `at` (epoch milliseconds), never negative. */
export function secondsUntil(at: number, now: number = Date.now()): number {
  return Math.max(0, Math.ceil((at - now) / 1000));
}
