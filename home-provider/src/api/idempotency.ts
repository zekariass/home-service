// When a write may reuse its Idempotency-Key (contracts: fulfilment.yaml `IdempotencyKey`, which
// assignment.yaml reuses). The server answers a retry with the same key, path and body with the
// first final answer, and the same key with another body with 422 `idempotency-key-reused`. So a
// key belongs to ONE body:
// - it is reused only to send that same body again after an outcome the app could not see (no
//   answer, a timeout, a 5xx, or 409 `idempotency-request-in-progress`), so the action is done
//   at most once;
// - a different body (the provider changed something) always gets a new key;
// - after any other final answer (a 4xx: invalid, too many, conflict) the attempt is over, and
//   the next save gets a new key.
import { ApiError } from './client';

/** The key a write was sent with, and its body in canonical form (see `canonicalJson`). */
export interface KeyedAttempt {
  readonly key: string;
  readonly body: string;
}

/**
 * The body as JSON with every object's keys sorted (follow-up of the PR #71 review): two bodies
 * with the same content are the same body, whatever order a screen built their fields in, so a
 * retry never gets a new key (and the action done twice) only because the order changed. Values
 * JSON leaves out (`undefined`, functions) are left out here too, as in what is sent.
 */
export function canonicalJson(value: unknown): string {
  return JSON.stringify(value, (_key, item: unknown) =>
    item !== null && typeof item === 'object' && !Array.isArray(item)
      ? Object.fromEntries(Object.entries(item as Record<string, unknown>).sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0)))
      : item,
  );
}

/** The key for sending `body`: the last attempt's when it sent this same body, else a new one. */
export function attemptFor(last: KeyedAttempt | undefined, body: unknown, newId: () => string): KeyedAttempt {
  const serialized = canonicalJson(body);
  return last !== undefined && last.body === serialized ? last : { key: newId(), body: serialized };
}

const IN_PROGRESS = 'urn:home-service:problem:idempotency-request-in-progress';

/** True when the write may or may not have been done: only then is its key kept for a retry. */
export function outcomeUnknown(error: unknown): boolean {
  if (!(error instanceof ApiError)) {
    return false;
  }
  if (error.kind === 'network' || error.kind === 'timeout' || error.kind === 'invalid-response') {
    return true;
  }
  return error.status !== undefined && (error.status >= 500 || (error.status === 409 && error.problemType === IN_PROGRESS));
}
