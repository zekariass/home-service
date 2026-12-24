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
      readonly kind: ProblemKind | "invalidForm";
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

/**
 * The Idempotency-Key for the user's next attempt at an action (fulfilment.yaml IdempotencyKey:
 * "generated once per intended action and repeated on every retry of it"). After an answer that
 * may be retried unchanged (the API was unreachable or failed, or is still handling the first
 * attempt), the same key goes out again, so the API runs the action at most once. After any final
 * answer (success, or a refusal the API keeps for that key), the next attempt is a new action with
 * a new key: reusing the old one would replay that answer, or be refused as reused with another body.
 */
export function nextAttemptKey(current: string, outcome: ActionOutcome, generate: () => string): string {
  if (outcome.status === "idle") return current;
  if (outcome.attempt !== current) return current;
  if (outcome.status === "failed" && outcome.retryable) return current;
  return generate();
}
