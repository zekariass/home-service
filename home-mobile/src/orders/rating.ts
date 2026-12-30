// Rating a visit (fulfilment.yaml createMyVisitRating, RATINGS AND FEEDBACK), on a slow network.
//
// - The request carries an Idempotency-Key (required). The API client retries a lost attempt with
//   the same key, so the server rates at most once and answers a replay with the first answer.
// - After an outcome the app could not see (no answer, a timeout, a 5xx, 409
//   `idempotency-request-in-progress`), the key is KEPT: the next tap sends the same key with the
//   same body (`attemptFor`, src/api/idempotency.ts), so the visit cannot be rated twice. A
//   changed answer gets a new key (the server would refuse the old key with another body); the
//   server's one-rating-per-visit rule (409) still holds.
// - After any final answer (rated, or refused: 403, 404, 409, 422, 429) the key is dropped and the
//   next try gets a new one, as the website does (PR #76).
// - Single-flight per visit: two taps in one frame share one request and one key.
//
// The kept keys live in memory for the session (`useRatingSender`), so leaving the rating screen
// and coming back after a lost answer still sends the same key. Feedback is never logged.
import { useEffect, useMemo } from 'react';

import { ApiError } from '@/api/client';
import { attemptFor, outcomeUnknown, type KeyedAttempt } from '@/api/idempotency';
import { useServices } from '@/services/app-services';
import type { AuthorizedApi } from '@/session/authorized-api';
import { useSession } from '@/session/session-context';

import { actionProblemOf, type ActionProblem } from './model';
import { createMyVisitRating, type CustomerRating, type CustomerRatingInput } from './orders-api';

/** fulfilment.yaml CustomerRatingInput.feedback: at most 1000 characters (code points). */
export const FEEDBACK_MAX_LENGTH = 1000;
/** fulfilment.yaml CustomerRatingInput.aspects: at most 10. */
const MAX_ASPECTS = 10;
const ASPECT_CODE = /^[a-z][a-z0-9_-]{0,39}$/;

export type FeedbackCheck = { readonly ok: true; readonly value: string | undefined } | { readonly ok: false; readonly problem: 'tooLong' | 'invalid' };

/** The feedback as it is sent: trimmed, none when empty; its length counted in characters, not UTF-16 units. */
export function checkFeedback(text: string): FeedbackCheck {
  const trimmed = text.trim();
  if (trimmed.length === 0) {
    return { ok: true, value: undefined };
  }
  if (trimmed.includes('\u0000')) {
    return { ok: false, problem: 'invalid' };
  }
  if (Array.from(trimmed).length > FEEDBACK_MAX_LENGTH) {
    return { ok: false, problem: 'tooLong' };
  }
  return { ok: true, value: trimmed };
}

/** The number of characters (code points) of a text, for the counter under the field. */
export function characterCount(text: string): number {
  return Array.from(text).length;
}

/**
 * The body: the overall score, the scores of the aspects the visit asks about (only those, in
 * their order, each once), and the feedback when there is some.
 */
export function ratingInput(
  overall: number,
  scores: Readonly<Record<string, number>>,
  aspects: readonly string[],
  feedback: string | undefined,
): CustomerRatingInput {
  const asked = [...new Set(aspects)].filter((code) => ASPECT_CODE.test(code)).slice(0, MAX_ASPECTS);
  const aspectScores = asked.flatMap((code) => {
    const score = scores[code];
    return score !== undefined && Number.isInteger(score) && score >= 1 && score <= 5 ? [{ code, score }] : [];
  });
  return {
    overall,
    ...(aspectScores.length > 0 ? { aspects: aspectScores } : {}),
    ...(feedback !== undefined ? { feedback } : {}),
  };
}

export type RatingOutcome =
  | { readonly kind: 'rated'; readonly rating: CustomerRating }
  | { readonly kind: 'failed'; readonly problem: ActionProblem; readonly reference: string | undefined; readonly fieldErrors: readonly string[] };

function fieldErrorsOf(error: unknown): readonly string[] {
  if (!(error instanceof ApiError)) {
    return [];
  }
  const errors = (error.problem as { readonly errors?: unknown } | undefined)?.errors;
  return Array.isArray(errors)
    ? errors.flatMap((item: unknown) => (typeof item === 'object' && item !== null && typeof (item as { pointer?: unknown }).pointer === 'string' ? [(item as { pointer: string }).pointer] : []))
    : [];
}

export class RatingSender {
  private readonly pending = new Map<string, KeyedAttempt>();
  private readonly inFlight = new Map<string, Promise<RatingOutcome>>();

  constructor(
    private readonly api: AuthorizedApi,
    private readonly newId: () => string,
  ) {}

  /** True while a rating of this visit waits for a retry with its kept key. */
  hasPending(occurrenceId: string): boolean {
    return this.pending.has(occurrenceId);
  }

  send(occurrenceId: string, input: CustomerRatingInput): Promise<RatingOutcome> {
    const running = this.inFlight.get(occurrenceId);
    if (running !== undefined) {
      return running;
    }
    const sending = this.sendOnce(occurrenceId, input).finally(() => this.inFlight.delete(occurrenceId));
    this.inFlight.set(occurrenceId, sending);
    return sending;
  }

  private async sendOnce(occurrenceId: string, input: CustomerRatingInput): Promise<RatingOutcome> {
    const attempt = attemptFor(this.pending.get(occurrenceId), input, this.newId);
    // Sent exactly as compared: the canonical form of the body.
    const sent = JSON.parse(attempt.body) as CustomerRatingInput;
    try {
      const rating = await createMyVisitRating(this.api, occurrenceId, sent, attempt.key);
      this.pending.delete(occurrenceId);
      return { kind: 'rated', rating };
    } catch (error) {
      if (outcomeUnknown(error)) {
        this.pending.set(occurrenceId, attempt);
      } else {
        this.pending.delete(occurrenceId);
      }
      return {
        kind: 'failed',
        problem: actionProblemOf(error),
        reference: error instanceof ApiError ? error.correlationId : undefined,
        fieldErrors: fieldErrorsOf(error),
      };
    }
  }
}

/**
 * One sender per signed-in session (by session ID), so a kept key outlives the rating screen but
 * not the session. Only the last session's is kept, and none once signed out: a kept attempt
 * holds the rating's body, feedback included. Every end of a session wipes the cache
 * (session-wipe.ts), whose clear signal drops the sender even when no rating screen is open to
 * see the sign-out.
 */
let current: { readonly sessionId: string; readonly api: AuthorizedApi; readonly sender: RatingSender } | undefined;

function senderFor(sessionId: string, api: AuthorizedApi, newId: () => string, clearSignal: AbortSignal): RatingSender {
  if (current !== undefined && current.sessionId === sessionId && current.api === api) {
    return current.sender;
  }
  const kept = { sessionId, api, sender: new RatingSender(api, newId) };
  // While a wipe runs the session is ending: its sender is not kept.
  if (clearSignal.aborted) {
    current = undefined;
    return kept.sender;
  }
  current = kept;
  clearSignal.addEventListener(
    'abort',
    () => {
      if (current === kept) {
        current = undefined;
      }
    },
    { once: true },
  );
  return kept.sender;
}

function dropSender(): void {
  current = undefined;
}

/** The sender kept for the session, if any (for tests: that none outlives a sign-out). */
export function keptRatingSender(): RatingSender | undefined {
  return current?.sender;
}

export function useRatingSender(): RatingSender | null {
  const { authorizedApi, newId, cache } = useServices();
  const { session } = useSession();
  const signedIn = session !== null && session.kind === 'customer';
  useEffect(() => {
    if (!signedIn) {
      dropSender();
    }
  }, [signedIn]);
  return useMemo(
    () => (authorizedApi === null || session === null || session.kind !== 'customer' ? null : senderFor(session.sessionId, authorizedApi, newId, cache.clearSignal)),
    [authorizedApi, newId, session, cache],
  );
}
