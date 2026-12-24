import type { ApiResult, InputError, PriceTestRun } from "./api";
import { isRetryable, problemKind, type ProblemKind } from "./problems";

/**
 * What a server action of the screen tells the form that started it. `attempt` is the
 * Idempotency-Key the action was sent with, so the form can tell whether it was its own answer.
 */
export type ActionOutcome =
  | { readonly status: "idle" }
  | { readonly status: "done"; readonly attempt: string | null; readonly versionId?: string }
  | {
      readonly status: "failed";
      readonly attempt: string | null;
      /** invalidForm: refused by the console itself; marketChanged: the page was for another market. */
      readonly kind: ProblemKind | "invalidForm" | "marketChanged";
      /** Whether the same request may be sent again unchanged, with the same Idempotency-Key. */
      readonly retryable: boolean;
      readonly correlationId: string | null;
      readonly errors: readonly InputError[];
      readonly testRun: PriceTestRun | null;
    };

export const IDLE: ActionOutcome = { status: "idle" };

/** The outcome of a failed API call, for the form. */
export function failedOutcome(result: Extract<ApiResult<unknown>, { ok: false }>, attempt: string | null): ActionOutcome {
  return {
    status: "failed",
    attempt,
    kind: problemKind(result.problem),
    retryable: isRetryable(result.problem),
    correlationId: result.correlationId,
    errors: result.problem.errors,
    testRun: result.problem.testRun,
  };
}

/** A form value the console itself refused before calling the API (for example an invalid time). */
export function invalidFormOutcome(attempt: string | null, errors: readonly InputError[] = []): ActionOutcome {
  return { status: "failed", attempt, kind: "invalidForm", retryable: false, correlationId: null, errors, testRun: null };
}

/** One attempt at a user action: its Idempotency-Key and the form values it was sent with. */
export interface Attempt {
  readonly key: string;
  readonly fields: readonly (readonly [string, string])[];
}

/**
 * Whether the last attempt is owed a retry with the same key: its answer says the API may not
 * have run it, or is still running it (unreachable, 5xx, 429, idempotency-request-in-progress).
 * Its outcome is unknown, so while it is owed the form's values are frozen: a retry repeats the
 * attempt exactly (fulfilment.yaml IdempotencyKey: "generated once per intended action and
 * repeated on every retry of it"), and the API runs the action at most once. Edited values would
 * either be refused (idempotency-key-reused) or, with a new key, be a second action next to an
 * earlier one that may have gone through; so they cannot be sent until the page is reloaded.
 */
export function retryOwed(attempt: Attempt | null, outcome: ActionOutcome): boolean {
  return attempt !== null && outcome.status === "failed" && outcome.retryable && outcome.attempt === attempt.key;
}

/**
 * The next attempt when the user submits: the owed attempt again, unchanged (same key, same
 * values, whatever the form now holds), or else a new action with a new key and the values
 * submitted. After a final answer (success, or a refusal the API keeps for that key) the old key
 * would replay that answer, or be refused as reused with another body.
 */
export function planAttempt(previous: Attempt | null, outcome: ActionOutcome, submitted: Attempt["fields"], generate: () => string): Attempt {
  if (previous !== null && retryOwed(previous, outcome)) return previous;
  return { key: generate(), fields: submitted };
}
