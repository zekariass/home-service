import type { ApiResult, InputError } from "./api";
import { problemKind, type ProblemContext, type ProblemKind } from "./problems";

/** The staff actions of the screens, named for the confirmation the page announces after one. */
export type RequestAction =
  | "startReview"
  | "requestClarification"
  | "decline"
  | "createOffer"
  | "updateDraft"
  | "revise"
  | "send"
  | "withdrawSent"
  | "discardDraft";

/**
 * What a server action of the screens tells the form that started it. These operations have no
 * Idempotency-Key (booking.yaml): a repeated attempt carries the same lockVersion and is answered
 * with 409 `concurrent-change` if the first one went through, so a retry never applies twice.
 */
export type ActionOutcome =
  | { readonly status: "idle" }
  | { readonly status: "done"; readonly action: RequestAction }
  | {
      readonly status: "failed";
      /** invalidForm: refused by the console itself; marketChanged: the page was for another market. */
      readonly kind: ProblemKind | "invalidForm" | "marketChanged";
      readonly correlationId: string | null;
      readonly errors: readonly InputError[];
    };

export const IDLE: ActionOutcome = { status: "idle" };

/** The outcome of a failed API call, for the form. */
export function failedOutcome(result: Extract<ApiResult<unknown>, { ok: false }>, context: ProblemContext = "other"): ActionOutcome {
  return { status: "failed", kind: problemKind(result.problem, context), correlationId: result.correlationId, errors: result.problem.errors };
}

/** A form value the console itself refused before calling the API (for example a missing reason). */
export function invalidFormOutcome(errors: readonly InputError[] = []): ActionOutcome {
  return { status: "failed", kind: "invalidForm", correlationId: null, errors };
}

/** A refusal by the console before anything reached the API. */
export function refusedOutcome(kind: "forbidden" | "unavailable" | "marketChanged"): ActionOutcome {
  return { status: "failed", kind, correlationId: null, errors: [] };
}
