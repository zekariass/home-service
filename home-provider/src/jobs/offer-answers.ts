// Accepting and declining a job offer on a slow or failing network (P1.K1 "a job offer can be
// accepted on a slow network"; assignment.yaml acceptMyJobOffer, declineMyJobOffer).
//
// - Each answer carries an Idempotency-Key (required by the contract). The API client retries
//   a lost or failed attempt with the same key, so the server does it at most once and answers
//   a replay with the current state.
// - When the app could not see the outcome (no answer, a timeout, a 5xx, or 409
//   `idempotency-request-in-progress`), the key is KEPT, and the next tap sends the same key
//   with the same body (`attemptFor`, src/api/idempotency.ts): accepting twice is impossible
//   even across retries the provider starts. A different body (another decline reason) gets a
//   new key. After any final answer the key is dropped.
// - Bodies carry no `recordedAt`. It is optional, the server's clock decides `respondBy`
//   anyway, and a phone whose clock runs ahead would get 422 `in_future`. So the accept body is
//   always `{}`, and a retry's body is the same.
// - Accepting has no lockVersion: MyJobOfferAcceptanceInput has none (the server serialises
//   answers under the provider lock).
// - 409 `job-offer-unavailable` never says why. The offer is read again (getMyJobOffer) so the
//   screen can say what became of it: expired, no longer available, or already accepted or
//   declined (an earlier answer whose reply was lost, for example after the app restarted).
//
// - Single-flight per offer and action: two taps in one frame (before the button is disabled)
//   share one request and one key (should-fix 3 of the #80 review).
//
// Pending keys live in memory, per session: an instance is made for each signed-in session
// (jobs-context.tsx) and dropped with it.
import { isHttpError } from '@/api/client';
import { attemptFor, outcomeUnknown, type KeyedAttempt } from '@/api/idempotency';
import type { AuthorizedApi } from '@/session/authorized-api';

import {
  JOB_OFFER_UNAVAILABLE,
  acceptMyJobOffer,
  declineMyJobOffer,
  getMyJobOffer,
  type JobDeclineReasonCode,
  type MyJob,
  type MyJobOffer,
} from './jobs-api';

export type AnswerOutcome<T> =
  /** Done: the job (accept) or the declined offer (decline). */
  | { readonly kind: 'done'; readonly value: T }
  /** The app could not see whether it was done. The key is kept: trying again is safe. */
  | { readonly kind: 'unknown'; readonly error: unknown }
  /** 409: the offer can no longer be answered. `offer` is its current state, when it could be read. */
  | { readonly kind: 'unavailable'; readonly offer: MyJobOffer | null }
  /** 404: not an offer made to this provider (any more). */
  | { readonly kind: 'gone' }
  /** Any other final answer (invalid, refused, signed out). */
  | { readonly kind: 'failed'; readonly error: unknown };

export class OfferAnswers {
  private readonly pending = new Map<string, KeyedAttempt>();
  /** The answer being sent, per slot: a second call while it runs gets the same outcome. */
  private readonly inFlight = new Map<string, Promise<AnswerOutcome<unknown>>>();

  constructor(
    private readonly api: AuthorizedApi,
    private readonly newId: () => string,
  ) {}

  /** True while an answer of this kind waits for a retry with its kept key. */
  hasPending(action: 'accept' | 'decline', assignmentId: string): boolean {
    return this.pending.has(`${action}:${assignmentId}`);
  }

  accept(assignmentId: string): Promise<AnswerOutcome<MyJob>> {
    return this.send('accept', assignmentId, {}, (body, key) => acceptMyJobOffer(this.api, assignmentId, body, key));
  }

  decline(assignmentId: string, reasonCode: JobDeclineReasonCode | undefined): Promise<AnswerOutcome<MyJobOffer>> {
    const body = reasonCode === undefined ? {} : { reasonCode };
    return this.send('decline', assignmentId, body, (sent, key) => declineMyJobOffer(this.api, assignmentId, sent, key));
  }

  private send<B extends object, T>(
    action: 'accept' | 'decline',
    assignmentId: string,
    body: B,
    request: (body: B, key: string) => Promise<T>,
  ): Promise<AnswerOutcome<T>> {
    const slot = `${action}:${assignmentId}`;
    const running = this.inFlight.get(slot) as Promise<AnswerOutcome<T>> | undefined;
    if (running !== undefined) {
      return running;
    }
    const sending = this.sendOnce(slot, assignmentId, body, request).finally(() => this.inFlight.delete(slot));
    this.inFlight.set(slot, sending);
    return sending;
  }

  private async sendOnce<B extends object, T>(
    slot: string,
    assignmentId: string,
    body: B,
    request: (body: B, key: string) => Promise<T>,
  ): Promise<AnswerOutcome<T>> {
    const attempt = attemptFor(this.pending.get(slot), body, this.newId);
    // Sent exactly as compared: the canonical form of the body.
    const sent = JSON.parse(attempt.body) as B;
    try {
      const value = await request(sent, attempt.key);
      this.pending.delete(slot);
      return { kind: 'done', value };
    } catch (error) {
      if (outcomeUnknown(error)) {
        this.pending.set(slot, attempt);
        return { kind: 'unknown', error };
      }
      this.pending.delete(slot);
      if (isHttpError(error, 409) && error.problemType === JOB_OFFER_UNAVAILABLE) {
        return { kind: 'unavailable', offer: await this.currentOffer(assignmentId) };
      }
      if (isHttpError(error, 404)) {
        return { kind: 'gone' };
      }
      return { kind: 'failed', error };
    }
  }

  private async currentOffer(assignmentId: string): Promise<MyJobOffer | null> {
    try {
      return await getMyJobOffer(this.api, assignmentId);
    } catch {
      return null; // the screen still says the offer is no longer open
    }
  }
}
