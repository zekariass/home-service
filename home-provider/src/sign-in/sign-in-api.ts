// Phone sign-in against the identity backend (contracts/openapi/modules/identity.yaml,
// implemented). Every request here is sent ONCE: asking for a code twice would send two SMS and
// cancel the first code, and a verification sent twice would spend an attempt. A slow or lost
// answer is reported, and the provider tries again. Copied from the customer app (home-mobile,
// P1.M1) with `accountType: PROVIDER` and without the step-up, which no provider action needs yet.
//
// Rate limits and lockout (429 with Retry-After). The contract gives both the same answer, with no
// problem type that tells them apart. A 429 when ASKING for a code says too many codes were
// asked for, with the wait; a 429 when VERIFYING a code means the phone is locked (or the client
// tried too many codes), and the app shows the "Sign-in paused" screen with the wait.
// FOLLOW-UP (identity, carried from P1.M1): a problem type for each would let the app word them exactly.
import type { Schema } from '@home-service/api-client';
import type { MessageKey } from '@home-service/i18n/provider';

import { ApiError, type ApiClient } from '@/api/client';
import type { SessionTokens } from '@/session/session-store';

export type OtpChallenge = Schema<'OtpChallenge'>;

export function requestSignInCode(
  api: ApiClient,
  request: { readonly phoneNumber: string; readonly language: string },
): Promise<OtpChallenge> {
  return api.request<OtpChallenge>('POST', '/api/v1/auth/otp/challenges', {
    body: { phoneNumber: request.phoneNumber, accountType: 'PROVIDER', language: request.language },
  });
}

export function verifySignInCode(
  api: ApiClient,
  request: { readonly challengeId: string; readonly code: string; readonly deviceId: string },
): Promise<SessionTokens> {
  return api.request<SessionTokens>('POST', '/api/v1/auth/otp/verifications', { body: request });
}

type SignInKey = MessageKey<'providerSignIn'>;

/** What a sign-in screen says about a failure: a message and, when it applies, the wait. */
export type SignInProblem =
  | { readonly kind: 'message'; readonly key: SignInKey; readonly reference?: string }
  | { readonly kind: 'wait'; readonly key: 'errors.tooManyCodes'; readonly minutes: number }
  | { readonly kind: 'locked'; readonly minutes: number | undefined };

/** Whole minutes, rounded up, of a Retry-After in seconds. */
export function minutesOf(seconds: number | undefined): number | undefined {
  return seconds === undefined || seconds <= 0 ? undefined : Math.ceil(seconds / 60);
}

function common(error: unknown): SignInProblem {
  if (error instanceof ApiError) {
    if (error.kind === 'network') {
      return { kind: 'message', key: 'errors.offline' };
    }
    if (error.kind === 'timeout') {
      return { kind: 'message', key: 'errors.timeout' };
    }
    if (error.status === 503) {
      return { kind: 'message', key: 'errors.unavailable', reference: error.correlationId };
    }
    return { kind: 'message', key: 'errors.generic', reference: error.correlationId };
  }
  return { kind: 'message', key: 'errors.generic' };
}

/** A failure to send a code. */
export function codeRequestProblem(error: unknown): SignInProblem {
  if (error instanceof ApiError && error.kind === 'http') {
    if (error.status === 400) {
      return { kind: 'message', key: 'errors.phoneRejected', reference: error.correlationId };
    }
    if (error.status === 429) {
      const minutes = minutesOf(error.retryAfterSeconds);
      return minutes === undefined ? { kind: 'message', key: 'errors.tooManyCodesLater' } : { kind: 'wait', key: 'errors.tooManyCodes', minutes };
    }
  }
  return common(error);
}

/** A failure to verify a code. */
export function verificationProblem(error: unknown): SignInProblem {
  if (error instanceof ApiError && error.kind === 'http') {
    // Wrong, expired or used: the contract does not say which, and neither does the app.
    if (error.status === 401 || error.status === 400) {
      return { kind: 'message', key: 'errors.codeWrong' };
    }
    if (error.status === 429) {
      return { kind: 'locked', minutes: minutesOf(error.retryAfterSeconds) };
    }
  }
  return common(error);
}
