import type { ApiResult, InputError } from "./api";
import { isRetryable, problemKind, type ProblemKind } from "./problems";

/**
 * What a server action of the screens tells the form that started it. `attempt` is the
 * Idempotency-Key the action was sent with, so the form can tell whether it was its own answer.
 * The same model as the catalogue screens (features/catalogue/outcome.ts), with the Market Pack
 * items of a 409 `market-pack-incomplete`.
 */
export type ActionOutcome =
  | { readonly status: "idle" }
  | { readonly status: "done"; readonly attempt: string | null }
  | {
      readonly status: "failed";
      readonly attempt: string | null;
      /** invalidForm: refused by the console itself. */
      readonly kind: ProblemKind | "invalidForm";
      /** Whether the same request may be sent again unchanged, with the same Idempotency-Key. */
      readonly retryable: boolean;
      readonly correlationId: string | null;
      readonly errors: readonly InputError[];
      /** The Market Pack items not done (409 market-pack-incomplete). */
      readonly items: readonly string[];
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
    items: result.problem.items,
  };
}

/** A form value the console itself refused before calling the API (for example invalid JSON). */
export function invalidFormOutcome(attempt: string | null, errors: readonly InputError[] = []): ActionOutcome {
  return { status: "failed", attempt, kind: "invalidForm", retryable: false, correlationId: null, errors, items: [] };
}

/** One attempt at a user action: its Idempotency-Key and the form values it was sent with. */
export interface Attempt {
  readonly key: string;
  readonly fields: readonly (readonly [string, string])[];
}

/**
 * Whether the last attempt is owed a retry with the same key: its answer says the API may not have
 * run it, or is still running it (unreachable, 5xx, 429, idempotency-request-in-progress). While it
 * is owed, the form's values are frozen, so a retry repeats the attempt exactly (fulfilment.yaml
 * IdempotencyKey) and the API runs the action at most once.
 */
export function retryOwed(attempt: Attempt | null, outcome: ActionOutcome): boolean {
  return attempt !== null && outcome.status === "failed" && outcome.retryable && outcome.attempt === attempt.key;
}

/** The next attempt: the owed attempt again, unchanged, or else a new action with a new key. */
export function planAttempt(previous: Attempt | null, outcome: ActionOutcome, submitted: Attempt["fields"], generate: () => string): Attempt {
  if (previous !== null && retryOwed(previous, outcome)) return previous;
  return { key: generate(), fields: submitted };
}
